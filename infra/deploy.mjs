#!/usr/bin/env node
// Deploys DriveSync AI to AWS using only Always-Free services (no S3, no SAM, no API Gateway):
//   DynamoDB table (provisioned 5/5) · Lambda (Node 22, Function URL) · SSM Parameter Store (standard)
//   CloudWatch Logs (7-day retention) · AWS Budgets zero-spend alert
//
//   node deploy.mjs [--region us-east-1] [--password "<owner password>"] [--email you@example.com] [--skip-build]
//   node deploy.mjs --package-only        (just build infra/drivesync-api.zip, no AWS calls)
//
// On the first deploy the script asks for the dashboard owner password (hidden input) and stores only
// its bcrypt hash in SSM. Later deploys keep it; use --set-password to change it. --email creates a budget alert that mails you if spend goes above $0.01.

import { execSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import bcrypt from 'bcryptjs'
import { STSClient, GetCallerIdentityCommand } from '@aws-sdk/client-sts'
import {
  DynamoDBClient, CreateTableCommand, DescribeTableCommand, UpdateTimeToLiveCommand, DescribeTimeToLiveCommand, waitUntilTableExists,
} from '@aws-sdk/client-dynamodb'
import { SSMClient, GetParameterCommand, PutParameterCommand } from '@aws-sdk/client-ssm'
import { IAMClient, GetRoleCommand, CreateRoleCommand, AttachRolePolicyCommand, PutRolePolicyCommand } from '@aws-sdk/client-iam'
import {
  LambdaClient, GetFunctionCommand, CreateFunctionCommand, UpdateFunctionCodeCommand, UpdateFunctionConfigurationCommand,
  PutFunctionConcurrencyCommand, GetFunctionUrlConfigCommand, CreateFunctionUrlConfigCommand, AddPermissionCommand,
  waitUntilFunctionActiveV2, waitUntilFunctionUpdatedV2,
} from '@aws-sdk/client-lambda'
import { CloudWatchLogsClient, CreateLogGroupCommand, PutRetentionPolicyCommand } from '@aws-sdk/client-cloudwatch-logs'
import { BudgetsClient, CreateBudgetCommand } from '@aws-sdk/client-budgets'

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, a, i, all) => {
    if (!a.startsWith('--')) return acc
    const next = all[i + 1]
    return [...acc, [a.slice(2), next && !next.startsWith('--') ? next : true]]
  }, []),
)

const REGION = args.region ?? process.env.AWS_REGION ?? 'us-east-1'
const APP = 'drivesync'
const TABLE = APP
const FUNCTION = `${APP}-api`
const ROLE = `${APP}-lambda-role`
const SSM_PREFIX = `/${APP}`
const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..')
const BUILD = join(ROOT, 'infra', '.build')
const ZIP = join(ROOT, 'infra', 'drivesync-api.zip')

const cfg = { region: REGION }
const sts = new STSClient(cfg)
const ddb = new DynamoDBClient(cfg)
const ssm = new SSMClient(cfg)
const iam = new IAMClient(cfg)
const lambda = new LambdaClient(cfg)
const logs = new CloudWatchLogsClient(cfg)
const budgets = new BudgetsClient({ region: 'us-east-1' })

const step = (msg) => console.log(`\n▸ ${msg}`)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const isName = (e, ...names) => names.includes(e?.name)

async function main() {
  if (args['package-only']) return build() // build the zip without touching AWS
  const id = await sts.send(new GetCallerIdentityCommand({}))
  console.log(`Account ${id.Account} · region ${REGION} · as ${id.Arn}`)
  if (id.Arn?.endsWith(':root')) {
    console.warn('⚠  You are deploying with ROOT account keys. Create an IAM user/role for day-to-day use.')
  }

  await table()
  await secrets()
  const roleArn = await role(id.Account)
  if (!args['skip-build']) build()
  const fnArn = await fn(roleArn)
  const url = await functionUrl()
  await logRetention()
  await budget(id.Account)

  console.log(`\n✔ Deployed. Dashboard and API: ${url}`)
  console.log(`  Phone app server address: ${url.replace(/\/$/, '')}`)
  console.log(`  Function: ${fnArn}`)
}

async function table() {
  step(`DynamoDB table "${TABLE}" (provisioned 5 RCU / 5 WCU, inside the always-free 25/25)`)
  try {
    await ddb.send(new DescribeTableCommand({ TableName: TABLE }))
    console.log('  exists')
  } catch (e) {
    if (!isName(e, 'ResourceNotFoundException')) throw e
    await ddb.send(new CreateTableCommand({
      TableName: TABLE,
      AttributeDefinitions: [{ AttributeName: 'pk', AttributeType: 'S' }, { AttributeName: 'sk', AttributeType: 'S' }],
      KeySchema: [{ AttributeName: 'pk', KeyType: 'HASH' }, { AttributeName: 'sk', KeyType: 'RANGE' }],
      ProvisionedThroughput: { ReadCapacityUnits: 5, WriteCapacityUnits: 5 },
    }))
    await waitUntilTableExists({ client: ddb, maxWaitTime: 120 }, { TableName: TABLE })
    console.log('  created')
  }
  const ttl = await ddb.send(new DescribeTimeToLiveCommand({ TableName: TABLE }))
  if (ttl.TimeToLiveDescription?.TimeToLiveStatus !== 'ENABLED') {
    await ddb.send(new UpdateTimeToLiveCommand({
      TableName: TABLE, TimeToLiveSpecification: { Enabled: true, AttributeName: 'expiresAt' },
    })).catch((e) => console.log(`  TTL: ${e.message}`))
    console.log('  TTL on expiresAt enabled (expired pairing codes are deleted for free)')
  }
}

async function getParam(name) {
  try {
    return (await ssm.send(new GetParameterCommand({ Name: name, WithDecryption: true }))).Parameter?.Value
  } catch (e) {
    if (isName(e, 'ParameterNotFound')) return undefined
    throw e
  }
}

async function secrets() {
  step(`Secrets in SSM Parameter Store (standard tier, free) under ${SSM_PREFIX}`)
  const hashName = `${SSM_PREFIX}/owner-password-hash`
  const jwtName = `${SSM_PREFIX}/jwt-secret`
  const existing = await getParam(hashName)
  let password = typeof args.password === 'string' ? args.password : process.env.DRIVESYNC_PASSWORD
  if (!password && (!existing || args['set-password'])) {
    if (!process.stdin.isTTY) throw new Error('First deploy: run in a terminal to type the owner password, or set DRIVESYNC_PASSWORD')
    password = await askHidden('  Choose the dashboard owner password (min 8 characters): ')
    const again = await askHidden('  Type it again: ')
    if (password !== again) throw new Error('Passwords did not match')
  }
  if (password) {
    if (password.length < 8) throw new Error('Password must be at least 8 characters')
    await ssm.send(new PutParameterCommand({ Name: hashName, Value: bcrypt.hashSync(password, 10), Type: 'SecureString', Overwrite: true }))
    console.log('  owner password hash saved')
  } else if (!existing) {
    throw new Error('First deploy: pass --password "<owner password>" (or set DRIVESYNC_PASSWORD)')
  } else {
    console.log('  owner password unchanged')
  }
  if (!(await getParam(jwtName))) {
    await ssm.send(new PutParameterCommand({ Name: jwtName, Value: randomBytes(48).toString('base64url'), Type: 'SecureString' }))
    console.log('  JWT secret generated')
  }
}

async function role(account) {
  step(`IAM role "${ROLE}" (least privilege: this table, these parameters, its own logs)`)
  let arn
  try {
    arn = (await iam.send(new GetRoleCommand({ RoleName: ROLE }))).Role.Arn
    console.log('  exists')
  } catch (e) {
    if (!isName(e, 'NoSuchEntityException', 'NoSuchEntity')) throw e
    arn = (await iam.send(new CreateRoleCommand({
      RoleName: ROLE,
      AssumeRolePolicyDocument: JSON.stringify({
        Version: '2012-10-17',
        Statement: [{ Effect: 'Allow', Principal: { Service: 'lambda.amazonaws.com' }, Action: 'sts:AssumeRole' }],
      }),
    }))).Role.Arn
    console.log('  created (waiting for IAM to propagate)')
    await sleep(10_000)
  }
  await iam.send(new AttachRolePolicyCommand({
    RoleName: ROLE, PolicyArn: 'arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole',
  }))
  await iam.send(new PutRolePolicyCommand({
    RoleName: ROLE,
    PolicyName: `${APP}-access`,
    PolicyDocument: JSON.stringify({
      Version: '2012-10-17',
      Statement: [
        {
          Effect: 'Allow',
          Action: ['dynamodb:GetItem', 'dynamodb:PutItem', 'dynamodb:DeleteItem', 'dynamodb:Query', 'dynamodb:UpdateItem'],
          Resource: `arn:aws:dynamodb:${REGION}:${account}:table/${TABLE}`,
        },
        {
          Effect: 'Allow',
          Action: ['ssm:GetParameters', 'ssm:GetParameter'],
          Resource: `arn:aws:ssm:${REGION}:${account}:parameter${SSM_PREFIX}/*`,
        },
      ],
    }),
  }))
  return arn
}

/** Reads a line from the terminal without echoing it. */
function askHidden(prompt) {
  return new Promise((resolve) => {
    const stdin = process.stdin
    process.stdout.write(prompt)
    stdin.setRawMode(true)
    stdin.resume()
    stdin.setEncoding('utf8')
    let value = ''
    const onData = (chunk) => {
      for (const ch of chunk) { // a paste arrives as one chunk
        const code = ch.charCodeAt(0)
        if (code === 13 || code === 10 || code === 4) {
          stdin.setRawMode(false)
          stdin.pause()
          stdin.off('data', onData)
          process.stdout.write(String.fromCharCode(10))
          return resolve(value)
        }
        if (code === 3) process.exit(130) // Ctrl+C
        if (code === 127 || code === 8) value = value.slice(0, -1)
        else if (code >= 32) value += ch
      }
    }
    stdin.on('data', onData)
  })
}

function sh(cmd, cwd) {
  execSync(cmd, { cwd, stdio: 'inherit' })
}

function build() {
  step('Building API + dashboard and packaging the Lambda zip')
  sh('npm run build', join(ROOT, 'web'))
  sh('npm run build', join(ROOT, 'api'))
  rmSync(BUILD, { recursive: true, force: true })
  rmSync(ZIP, { force: true })
  mkdirSync(BUILD, { recursive: true })
  cpSync(join(ROOT, 'api', 'dist'), join(BUILD, 'dist'), { recursive: true })
  cpSync(join(ROOT, 'api', 'public'), join(BUILD, 'public'), { recursive: true })
  const pkg = JSON.parse(readFileSync(join(ROOT, 'api', 'package.json'), 'utf8'))
  // The Node 22 Lambda runtime already ships AWS SDK v3, so leave it out to keep the zip small.
  const deps = Object.fromEntries(Object.entries(pkg.dependencies).filter(([n]) => !n.startsWith('@aws-sdk/')))
  writeFileSync(join(BUILD, 'package.json'), JSON.stringify({ name: pkg.name, version: pkg.version, dependencies: deps }, null, 2))
  sh('npm install --omit=dev --no-audit --no-fund --no-package-lock', BUILD)
  if (process.platform === 'win32') {
    sh(`"${process.env.SystemRoot}\\System32\\tar.exe" -a -cf "${ZIP}" dist public node_modules package.json`, BUILD)
  } else {
    sh(`zip -qr "${ZIP}" dist public node_modules package.json`, BUILD)
  }
  const mb = statSync(ZIP).size / 1024 / 1024
  console.log(`  ${ZIP} (${mb.toFixed(1)} MB)`)
  if (mb > 49) throw new Error('Zip is over the 50 MB direct-upload limit')
}

async function fn(roleArn) {
  step(`Lambda function "${FUNCTION}" (Node 22, 512 MB)`)
  if (!existsSync(ZIP)) throw new Error(`Missing ${ZIP}; run without --skip-build`)
  const ZipFile = readFileSync(ZIP)
  const Environment = { Variables: { TABLE_NAME: TABLE, SSM_PREFIX, NODE_ENV: 'production' } }
  const settings = { Runtime: 'nodejs22.x', Handler: 'dist/lambda.handler', MemorySize: 512, Timeout: 15, Environment, Role: roleArn }
  let arn
  try {
    await lambda.send(new GetFunctionCommand({ FunctionName: FUNCTION }))
    await lambda.send(new UpdateFunctionCodeCommand({ FunctionName: FUNCTION, ZipFile }))
    await waitUntilFunctionUpdatedV2({ client: lambda, maxWaitTime: 120 }, { FunctionName: FUNCTION })
    arn = (await lambda.send(new UpdateFunctionConfigurationCommand({ FunctionName: FUNCTION, ...settings }))).FunctionArn
    await waitUntilFunctionUpdatedV2({ client: lambda, maxWaitTime: 120 }, { FunctionName: FUNCTION })
    console.log('  updated')
  } catch (e) {
    if (!isName(e, 'ResourceNotFoundException')) throw e
    for (let attempt = 1; ; attempt++) {
      try {
        arn = (await lambda.send(new CreateFunctionCommand({ FunctionName: FUNCTION, Code: { ZipFile }, ...settings }))).FunctionArn
        break
      } catch (err) {
        // a brand-new role can take a few seconds before Lambda may assume it
        if (attempt < 6 && isName(err, 'InvalidParameterValueException')) { await sleep(5000); continue }
        throw err
      }
    }
    await waitUntilFunctionActiveV2({ client: lambda, maxWaitTime: 120 }, { FunctionName: FUNCTION })
    console.log('  created')
  }
  try {
    // caps how many copies can run at once, so a flood of requests cannot run up usage
    await lambda.send(new PutFunctionConcurrencyCommand({ FunctionName: FUNCTION, ReservedConcurrentExecutions: 5 }))
    console.log('  reserved concurrency 5')
  } catch (e) {
    console.log(`  reserved concurrency not set (${e.message}). New accounts have a low concurrency quota; this is fine.`)
  }
  return arn
}

async function functionUrl() {
  step('Function URL (public HTTPS endpoint, no API Gateway needed)')
  let url
  try {
    url = (await lambda.send(new GetFunctionUrlConfigCommand({ FunctionName: FUNCTION }))).FunctionUrl
    console.log('  exists')
  } catch (e) {
    if (!isName(e, 'ResourceNotFoundException')) throw e
    url = (await lambda.send(new CreateFunctionUrlConfigCommand({ FunctionName: FUNCTION, AuthType: 'NONE' }))).FunctionUrl
    console.log('  created')
  }
  // The app does its own auth (owner JWT / device token), so the URL itself is public.
  const perms = [
    { StatementId: 'public-url', Action: 'lambda:InvokeFunctionUrl', FunctionUrlAuthType: 'NONE' },
    { StatementId: 'public-url-invoke', Action: 'lambda:InvokeFunction', InvokedViaFunctionUrl: true },
  ]
  for (const p of perms) {
    try {
      await lambda.send(new AddPermissionCommand({ FunctionName: FUNCTION, Principal: '*', ...p }))
    } catch (e) {
      if (!isName(e, 'ResourceConflictException')) throw e
    }
  }
  return url
}

async function logRetention() {
  step('CloudWatch log retention: 7 days (keeps logs well inside the free 5 GB)')
  const name = `/aws/lambda/${FUNCTION}`
  await logs.send(new CreateLogGroupCommand({ logGroupName: name })).catch((e) => {
    if (!isName(e, 'ResourceAlreadyExistsException')) throw e
  })
  await logs.send(new PutRetentionPolicyCommand({ logGroupName: name, retentionInDays: 7 }))
}

async function budget(account) {
  step('Zero-spend budget alert')
  if (typeof args.email !== 'string') {
    console.log('  skipped (pass --email you@example.com to get an email if the bill goes above $0.01)')
    return
  }
  try {
    await budgets.send(new CreateBudgetCommand({
      AccountId: account,
      Budget: {
        BudgetName: `${APP}-zero-spend`,
        BudgetType: 'COST',
        TimeUnit: 'MONTHLY',
        BudgetLimit: { Amount: '0.01', Unit: 'USD' },
      },
      NotificationsWithSubscribers: [{
        Notification: { NotificationType: 'ACTUAL', ComparisonOperator: 'GREATER_THAN', Threshold: 100, ThresholdType: 'PERCENTAGE' },
        Subscribers: [{ SubscriptionType: 'EMAIL', Address: args.email }],
      }],
    }))
    console.log('  created')
  } catch (e) {
    if (isName(e, 'DuplicateRecordException')) console.log('  exists')
    else console.log(`  not created: ${e.message}`)
  }
}

main().catch((e) => {
  console.error(`\n✖ ${e.name ?? 'Error'}: ${e.message}`)
  process.exit(1)
})

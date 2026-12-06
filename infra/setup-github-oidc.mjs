#!/usr/bin/env node
// One-time setup so GitHub Actions can deploy WITHOUT storing AWS keys in GitHub.
// Creates (or updates):
//   - the GitHub OIDC identity provider in IAM (token.actions.githubusercontent.com)
//   - role "drivesync-github-deploy" that only this repo's production environment (main branch) can assume,
//     allowed to manage only DriveSync's own table, parameters, function, roles and logs
//
//   node setup-github-oidc.mjs --repo owner/name [--region us-east-1]
// Prints the role ARN; save it as the repository variable AWS_DEPLOY_ROLE_ARN.

import { execSync } from 'node:child_process'
import { STSClient, GetCallerIdentityCommand } from '@aws-sdk/client-sts'
import {
  IAMClient, ListOpenIDConnectProvidersCommand, CreateOpenIDConnectProviderCommand,
  GetRoleCommand, CreateRoleCommand, UpdateAssumeRolePolicyCommand, PutRolePolicyCommand,
} from '@aws-sdk/client-iam'

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, a, i, all) => (a.startsWith('--') ? [...acc, [a.slice(2), all[i + 1]]] : acc), []),
)
const REPO = args.repo
const REGION = args.region ?? process.env.AWS_REGION ?? 'us-east-1'
if (!REPO || !/^[\w.-]+\/[\w.-]+$/.test(REPO)) {
  console.error('Usage: node setup-github-oidc.mjs --repo owner/name')
  process.exit(1)
}

const ROLE = 'drivesync-github-deploy'
const ISSUER = 'token.actions.githubusercontent.com'
const iam = new IAMClient({ region: REGION })
const sts = new STSClient({ region: REGION })

/**
 * GitHub's OIDC subject prefix for the repo. Newer repos use immutable ids
 * (repo:owner@123/name@456), older ones repo:owner/name. Ask GitHub which one applies.
 */
function subjectPrefix() {
  if (args['sub-prefix']) return args['sub-prefix']
  try {
    const out = execSync(`gh api repos/${REPO}/actions/oidc/customization/sub`, {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore'],
    })
    const prefix = JSON.parse(out).sub_claim_prefix
    if (prefix) return prefix
  } catch {
    /* gh not installed, not signed in, or repo uses the default subject */
  }
  return `repo:${REPO}`
}

async function main() {
  const account = (await sts.send(new GetCallerIdentityCommand({}))).Account
  const providerArn = `arn:aws:iam::${account}:oidc-provider/${ISSUER}`

  const providers = await iam.send(new ListOpenIDConnectProvidersCommand({}))
  if (providers.OpenIDConnectProviderList?.some((p) => p.Arn === providerArn)) {
    console.log('▸ GitHub OIDC provider exists')
  } else {
    await iam.send(new CreateOpenIDConnectProviderCommand({
      Url: `https://${ISSUER}`,
      ClientIDList: ['sts.amazonaws.com'],
      // AWS validates GitHub's certificate itself; the thumbprint is required by the API but not used for this issuer
      ThumbprintList: ['6938fd4d98bab03faadb97b34396831e3780aea1'],
    }))
    console.log('▸ GitHub OIDC provider created')
  }

  const trust = JSON.stringify({
    Version: '2012-10-17',
    Statement: [{
      Effect: 'Allow',
      Principal: { Federated: providerArn },
      Action: 'sts:AssumeRoleWithWebIdentity',
      Condition: {
        StringEquals: {
          [`${ISSUER}:aud`]: 'sts.amazonaws.com',
          // only this repository's 'production' environment, which GitHub limits to the main branch
          [`${ISSUER}:sub`]: `${subjectPrefix()}:environment:production`,
        },
      },
    }],
  })

  let roleArn
  try {
    roleArn = (await iam.send(new GetRoleCommand({ RoleName: ROLE }))).Role.Arn
    await iam.send(new UpdateAssumeRolePolicyCommand({ RoleName: ROLE, PolicyDocument: trust }))
    console.log(`▸ Role ${ROLE} exists (trust policy refreshed)`)
  } catch (e) {
    if (e.name !== 'NoSuchEntityException' && e.name !== 'NoSuchEntity') throw e
    roleArn = (await iam.send(new CreateRoleCommand({
      RoleName: ROLE,
      AssumeRolePolicyDocument: trust,
      Description: `GitHub Actions deploy for ${REPO} (production environment)`,
      MaxSessionDuration: 3600,
    }))).Role.Arn
    console.log(`▸ Role ${ROLE} created`)
  }

  const arn = (svc, res) => `arn:aws:${svc}:${REGION}:${account}:${res}`
  const policy = {
    Version: '2012-10-17',
    Statement: [
      { Sid: 'Identity', Effect: 'Allow', Action: 'sts:GetCallerIdentity', Resource: '*' },
      {
        Sid: 'Table', Effect: 'Allow',
        Action: ['dynamodb:DescribeTable', 'dynamodb:CreateTable', 'dynamodb:DescribeTimeToLive', 'dynamodb:UpdateTimeToLive'],
        Resource: arn('dynamodb', 'table/drivesync'),
      },
      {
        Sid: 'Parameters', Effect: 'Allow',
        Action: ['ssm:GetParameter', 'ssm:GetParameters', 'ssm:PutParameter'],
        Resource: arn('ssm', 'parameter/drivesync/*'),
      },
      {
        Sid: 'LambdaRole', Effect: 'Allow',
        Action: ['iam:GetRole', 'iam:CreateRole', 'iam:AttachRolePolicy', 'iam:PutRolePolicy', 'iam:PassRole'],
        Resource: `arn:aws:iam::${account}:role/drivesync-lambda-role`,
      },
      {
        Sid: 'Function', Effect: 'Allow',
        Action: [
          'lambda:GetFunction', 'lambda:CreateFunction', 'lambda:UpdateFunctionCode', 'lambda:UpdateFunctionConfiguration',
          'lambda:PutFunctionConcurrency', 'lambda:GetFunctionUrlConfig', 'lambda:CreateFunctionUrlConfig',
          'lambda:AddPermission', 'lambda:GetFunctionConfiguration',
        ],
        Resource: arn('lambda', 'function:drivesync-api'),
      },
      {
        Sid: 'Logs', Effect: 'Allow',
        Action: ['logs:CreateLogGroup', 'logs:PutRetentionPolicy'],
        Resource: arn('logs', 'log-group:/aws/lambda/drivesync-api*'),
      },
    ],
  }
  await iam.send(new PutRolePolicyCommand({ RoleName: ROLE, PolicyName: 'drivesync-deploy', PolicyDocument: JSON.stringify(policy) }))
  console.log('▸ Deploy permissions set (DriveSync resources only)')
  console.log(`\nAWS_DEPLOY_ROLE_ARN=${roleArn}`)
}

main().catch((e) => {
  console.error(`✖ ${e.name}: ${e.message}`)
  process.exit(1)
})

// Creates the single DynamoDB table in DynamoDB Local (docker) for development.
import '../src/env';
import { CreateTableCommand, DynamoDBClient, ResourceInUseException } from '@aws-sdk/client-dynamodb';

async function main() {
  const endpoint = process.env.DYNAMO_ENDPOINT ?? 'http://localhost:8000';
  const client = new DynamoDBClient({
    region: 'us-east-1',
    endpoint,
    credentials: { accessKeyId: 'local', secretAccessKey: 'local' },
  });
  try {
    await client.send(
      new CreateTableCommand({
        TableName: process.env.TABLE_NAME ?? 'drivesync',
        AttributeDefinitions: [
          { AttributeName: 'pk', AttributeType: 'S' },
          { AttributeName: 'sk', AttributeType: 'S' },
        ],
        KeySchema: [
          { AttributeName: 'pk', KeyType: 'HASH' },
          { AttributeName: 'sk', KeyType: 'RANGE' },
        ],
        ProvisionedThroughput: { ReadCapacityUnits: 5, WriteCapacityUnits: 5 },
      }),
    );
    console.log(`Created table at ${endpoint}`);
  } catch (e) {
    if (e instanceof ResourceInUseException) console.log('Table already exists');
    else throw e;
  }
}
main();

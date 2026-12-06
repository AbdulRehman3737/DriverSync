import './env';
import 'reflect-metadata';
import serverlessExpress from '@codegenie/serverless-express';
import { NestFactory } from '@nestjs/core';
import type { NestExpressApplication } from '@nestjs/platform-express';
import type { Handler } from 'aws-lambda';
import { AppModule } from './app.module';
import { loadConfig } from './config';

let cached: Handler | undefined;

async function bootstrap(): Promise<Handler> {
  await loadConfig();
  const app = await NestFactory.create<NestExpressApplication>(AppModule, { logger: ['error', 'warn'] });
  app.useBodyParser('json', { limit: '2mb' });
  await app.init();
  return serverlessExpress({ app: app.getHttpAdapter().getInstance() });
}

/** AWS Lambda entry point (Function URL). The Nest app is reused across warm invocations. */
export const handler: Handler = async (event, context, callback) => {
  cached = cached ?? (await bootstrap());
  return cached(event, context, callback);
};

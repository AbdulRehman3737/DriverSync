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
  return serverlessExpress({
    app: app.getHttpAdapter().getInstance(),
    // Function URLs return text unless told otherwise: send fonts, images etc. base64-encoded
    // so the browser gets the exact bytes (otherwise woff2 fonts arrive corrupted).
    binarySettings: { isBinary: ({ headers }: { headers: Record<string, unknown> }) => isBinaryType(headers) },
  });
}

const TEXT_TYPES = /^(text\/|application\/(json|javascript|xml)|image\/svg\+xml)/i;

export function isBinaryType(headers: Record<string, unknown>): boolean {
  const type = String(headers['content-type'] ?? headers['Content-Type'] ?? '');
  const encoding = String(headers['content-encoding'] ?? '');
  if (encoding && encoding !== 'identity') return true; // compressed bodies are binary
  return type !== '' && !TEXT_TYPES.test(type);
}

/** AWS Lambda entry point (Function URL). The Nest app is reused across warm invocations. */
export const handler: Handler = async (event, context, callback) => {
  cached = cached ?? (await bootstrap());
  return cached(event, context, callback);
};

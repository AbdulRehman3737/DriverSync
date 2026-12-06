// Loaded first by main.ts so .env values exist before config.ts reads process.env.
try {
  // eslint-disable-next-line @typescript-eslint/no-var-requires
  require('dotenv').config();
} catch {
  /* dotenv is a dev dependency and is not in the Lambda bundle */
}

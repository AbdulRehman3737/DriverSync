// Usage: npm run hash-password -- "your password"
// Prints a bcrypt hash to put in OWNER_PASSWORD_HASH (.env) or SSM.
import bcrypt from 'bcryptjs';

const pw = process.argv[2];
if (!pw || pw.length < 8) {
  console.error('Usage: npm run hash-password -- "<password, at least 8 characters>"');
  process.exit(1);
}
console.log(bcrypt.hashSync(pw, 10));

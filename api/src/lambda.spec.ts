import { isBinaryType } from './lambda';

describe('isBinaryType (Lambda Function URL responses)', () => {
  it('treats fonts and raster images as binary', () => {
    expect(isBinaryType({ 'content-type': 'font/woff2' })).toBe(true);
    expect(isBinaryType({ 'content-type': 'image/png' })).toBe(true);
    expect(isBinaryType({ 'content-type': 'text/html', 'content-encoding': 'gzip' })).toBe(true);
  });

  it('keeps text, JSON, JS, CSS and SVG as text', () => {
    for (const t of ['text/html; charset=utf-8', 'application/json', 'application/javascript', 'text/css', 'image/svg+xml']) {
      expect(isBinaryType({ 'content-type': t })).toBe(false);
    }
  });
});

import test from 'node:test';
import assert from 'node:assert/strict';

// Inside the Android app the page origin is appassets.androidplatform.net; data must be requested from that same origin
// (the app serves /broadcast/ natively) so the web engine's cross-origin rule never applies.
test('inside the Android app, broadcast data is read from the app origin', async () => {
  globalThis.location = new URL('https://appassets.androidplatform.net/assets/web/index.html');
  try {
    const m = await import('../web/broadcast.js?android-app');
    assert.equal(m.LIVE_BASE, 'https://appassets.androidplatform.net/broadcast/');
    assert.equal(m.SNAPSHOT_BASE, 'https://appassets.androidplatform.net/broadcast/');
  } finally { delete globalThis.location; }
});

test('outside the app, the original addresses are kept', async () => {
  const m = await import('../web/broadcast.js?plain');
  assert.match(m.LIVE_BASE, /^https:\/\/.*supabase\.co\//);
  assert.equal(m.SNAPSHOT_BASE, 'https://spelunkr.tv/broadcast/');
});

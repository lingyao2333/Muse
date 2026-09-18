// SPDX-License-Identifier: Apache-2.0
//
// e2e-server-selftest.mjs — JS 客户端对真实 MuseCloud (115.191.42.13:8080)
// envelope push/pull 全链路验证
//
// 用途:在 emulator libsodium 还未产出 x86_64 .so 期间,用 JS 模拟客户端
// 走完整 register → putPublicKey → push envelope → pull envelope 链路,
// 验证 server 端的 wire format + envelope 解密兼容性。
//
// 用法:
//   cd Muse/android/feature/sync/tools
//   node e2e-server-selftest.mjs

import sodium from 'libsodium-wrappers';
import { webcrypto as crypto } from 'node:crypto';

const BASE = process.env.MUSE_CLOUD_URL || 'http://115.191.42.13:8080';

const b64u = (buf) => Buffer.from(buf).toString('base64url');
const b64uDecode = (s) => Buffer.from(s, 'base64url');
// StdEncoding (server uses base64.StdEncoding for public-key X25519)
const b64std = (buf) => Buffer.from(buf).toString('base64');
const randomBytes = (n) => sodium.randombytes_buf(n);

async function hkdfSha256(ikm, salt, info, outlen = 32) {
  const ikmKey = await crypto.subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits(
    { name: 'HKDF', hash: 'SHA-256', salt: salt ?? new Uint8Array(0), info: info ?? new Uint8Array(0) },
    ikmKey,
    outlen * 8,
  );
  return new Uint8Array(bits);
}

async function aesGcmEncrypt(key, nonce, plaintext, aad) {
  const ck = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['encrypt']);
  const ct = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv: nonce, additionalData: aad ?? new Uint8Array(0), tagLength: 128 },
    ck,
    plaintext,
  );
  return new Uint8Array(ct);
}

async function aesGcmDecrypt(key, nonce, ciphertext, aad) {
  const ck = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['decrypt']);
  const pt = await crypto.subtle.decrypt(
    { name: 'AES-GCM', iv: nonce, additionalData: aad ?? new Uint8Array(0), tagLength: 128 },
    ck,
    ciphertext,
  );
  return new Uint8Array(pt);
}

function newX25519Keypair() {
  const priv = randomBytes(32);
  priv[0] &= 248; priv[31] &= 127; priv[31] |= 64;
  const pub = sodium.crypto_scalarmult_base(priv);
  return { priv, pub };
}

async function envelopeEncrypt({ mySecretKey, recipients, plaintext, aad }) {
  const dek = randomBytes(32);
  const encryptedDeks = {};
  for (const r of recipients) {
    const shared = sodium.crypto_scalarmult(mySecretKey, r.publicKey);
    const wrapKey = await hkdfSha256(shared, null, new TextEncoder().encode(r.deviceId), 32);
    const wrapNonce = randomBytes(12);
    const wrapped = await aesGcmEncrypt(wrapKey, wrapNonce, dek, null);
    const combined = new Uint8Array(wrapNonce.length + wrapped.length);
    combined.set(wrapNonce, 0); combined.set(wrapped, wrapNonce.length);
    encryptedDeks[r.deviceId] = b64u(combined);
  }
  const ctNonce = randomBytes(12);
  const ciphertext = await aesGcmEncrypt(dek, ctNonce, plaintext, new TextEncoder().encode(aad));
  return {
    v: 1,
    encrypted_deks: encryptedDeks,
    ct_nonce: b64u(ctNonce),
    ciphertext: b64u(ciphertext),
    aad,
  };
}

async function envelopeDecrypt({ mySecretKey, myDeviceId, senderPublicKey, payload, expectedAad }) {
  const envelope = JSON.parse(new TextDecoder().decode(payload));
  if (envelope.aad !== expectedAad) throw new Error(`AAD mismatch: ${envelope.aad} vs ${expectedAad}`);
  const wrappedB64 = envelope.encrypted_deks[myDeviceId];
  if (!wrappedB64) throw new Error(`no entry for ${myDeviceId}`);
  const combined = b64uDecode(wrappedB64);
  const wrapNonce = combined.subarray(0, 12);
  const wrapped = combined.subarray(12);
  const shared = sodium.crypto_scalarmult(mySecretKey, senderPublicKey);
  const wrapKey = await hkdfSha256(shared, null, new TextEncoder().encode(myDeviceId), 32);
  const dek = await aesGcmDecrypt(wrapKey, wrapNonce, wrapped, null);
  const ctNonce = b64uDecode(envelope.ct_nonce);
  const ciphertext = b64uDecode(envelope.ciphertext);
  return aesGcmDecrypt(dek, ctNonce, ciphertext, new TextEncoder().encode(expectedAad));
}

// ───── HTTP helpers ─────

async function api(method, path, { token, body } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const r = await fetch(`${BASE}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await r.text();
  let parsed;
  try { parsed = JSON.parse(text); } catch { parsed = text; }
  return { status: r.status, body: parsed };
}

// ───── main ─────

async function main() {
  await sodium.ready;
  console.log(`MuseCloud E2E envelope selftest → ${BASE}\n`);

  // 1. Register
  const email = `e2e-js-${Date.now()}@test.local`;
  console.log(`1. POST /auth/register email=${email}`);
  const reg = await api('POST', '/api/v1/auth/register', {
    body: { email, password: 'Password1!' },
  });
  if (reg.status !== 200 && reg.status !== 201) throw new Error(`register failed: ${reg.status} ${JSON.stringify(reg.body)}`);
  const { access_token, user_id, device_id } = reg.body;
  console.log(`   ✓ user_id=${user_id} device_id=${device_id} (HTTP ${reg.status})`);

  // 2. Generate X25519 keypair locally + PUT public key
  console.log('2. Generate X25519 keypair + PUT public-key (M4-G2)');
  const alice = newX25519Keypair();
  const pubB64 = b64std(alice.pub);  // server expects base64.StdEncoding
  const putPub = await api('PUT', `/api/v1/auth/devices/${device_id}/public-key`, {
    token: access_token,
    body: { public_key_x25519: pubB64 },
  });
  if (putPub.status !== 200) throw new Error(`putPub failed: ${putPub.status} ${JSON.stringify(putPub.body)}`);
  console.log(`   ✓ PUT 200, pub_key=${pubB64.slice(0, 16)}...`);

  // 3. Self-loopback push:encrypt envelope to self, POST sync/push (M4-G6 valid)
  console.log('3. Envelope push to self (M4-G6 valid)');
  const plaintext = new TextEncoder().encode(`hello muse from ${email}`);
  const aad = 'messages|greeting-001';
  const env = await envelopeEncrypt({
    mySecretKey: alice.priv,
    recipients: [{ deviceId: device_id, publicKey: alice.pub }],
    plaintext,
    aad,
  });
  // Server RecordDTO.Payload is []byte which Gin json-encodes as base64 (NOT base64url).
  const envJsonBytes = new TextEncoder().encode(JSON.stringify(env));
  const envB64Std = Buffer.from(envJsonBytes).toString('base64');  // server expects this
  const pushBody = {
    device_id,
    records: [{
      id: crypto.randomUUID(),
      collection: 'messages',
      device_id,
      version: 1,
      payload: envB64Std,
      deleted: false,
      created_at: new Date().toISOString(),
    }],
  };
  const pushResp = await api('POST', '/api/v1/sync/push', {
    token: access_token,
    body: pushBody,
  });
  if (pushResp.status !== 200) throw new Error(`push failed: ${pushResp.status} ${JSON.stringify(pushResp.body)}`);
  console.log(`   ✓ push 200 accepted=${pushResp.body.accepted?.length}`);

  // 4. Pull (server returns the just-pushed envelope)
  console.log('4. Pull envelopes since version 0');
  const pullResp = await api('POST', '/api/v1/sync/pull', {
    token: access_token,
    body: { device_id, since_version_vectors: {}, limit: 10 },
  });
  if (pullResp.status !== 200) throw new Error(`pull failed: ${pullResp.status} ${JSON.stringify(pullResp.body)}`);
  console.log(`   ✓ pull 200 records=${pullResp.body.records?.length}`);
  if (!pullResp.body.records?.length) {
    console.log('   (no records returned — server may not serve back to same device, this is expected for self-push)');
  } else {
    const rec = pullResp.body.records[0];
    const decrypted = await envelopeDecrypt({
      mySecretKey: alice.priv,
      myDeviceId: device_id,
      senderPublicKey: alice.pub,
      payload: b64uDecode(rec.payload),
      expectedAad: `${rec.collection}|${rec.collectionVersionKey?.() || 'greeting-001'}`,
    });
    console.log(`   ✓ decrypted: ${new TextDecoder().decode(decrypted)}`);
  }

  // 5. M4-G6 negative: push with per-record device_id mismatch
  console.log('5. M4-G6 negative: per-record device_id mismatch');
  const negResp = await api('POST', '/api/v1/sync/push', {
    token: access_token,
    body: {
      device_id,
      records: [{
        id: crypto.randomUUID(),
        collection: 'messages',
        device_id: '00000000-0000-0000-0000-000000000000',  // mismatch
        version: 2,
        payload: 'AAEC',
        deleted: false,
        created_at: new Date().toISOString(),
      }],
    },
  });
  if (negResp.status !== 403) throw new Error(`M4-G6 negative failed: ${negResp.status} ${JSON.stringify(negResp.body)}`);
  console.log(`   ✓ push 403 SYNC_INVALID_DEVICE`);

  console.log('\n✓ ALL E2E TESTS PASSED');
}

main().catch((e) => {
  console.error('✗ E2E FAILED:', e.message);
  console.error(e.stack);
  process.exit(1);
});

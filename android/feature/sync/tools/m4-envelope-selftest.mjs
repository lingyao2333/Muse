// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// M4.5-A.1 — JS/Node 自检脚本:ECIES 信封加密 push/pull 链路
//
// 用途:MuseCloud 服务器未启期间,用纯 Node 跑通 §5.4 wire format 的
// push/pull 链路,验证算法正确性 + envelope 序列化兼容性(与 Kotlin 端 byte-for-byte 兼容)。
//
// 算法对齐(严格按 EnvelopeEncryptor.kt):
//   1. DEK = SecureRandom(32)
//   2. 对每个 recipient:
//        shared  = X25519.ECDH(my_priv, recipient_pub)
//        wrapKey = HKDF-SHA256(shared, salt=null, info=recipient_device_id, L=32)
//        wrapNonce  = SecureRandom(12)
//        wrapped    = AES-256-GCM(wrapKey, wrapNonce, plaintext=DEK, aad=null)
//        encryptedDeks[deviceId] = base64url(wrapNonce || wrapped)
//   3. ctNonce  = SecureRandom(12)
//   4. ct       = AES-256-GCM(DEK, ctNonce, plaintext, aad=collection|key)
//   5. envelope = { v=1, encrypted_deks, ct_nonce, ciphertext, aad }
//   6. payload  = UTF-8 bytes of JSON(envelope)
//
// 用 libsodium-wrappers + Node 22 内置 crypto.subtle。
//
// 用法:
//   node m4-envelope-selftest.mjs              # 跑所有用例
//   node m4-envelope-selftest.mjs --json       # 输出 envelope JSON 样本(便于与 Kotlin 对比)
//
// 退出码:0 PASS / 1 FAIL。

import sodium from 'libsodium-wrappers';
import { webcrypto as crypto } from 'node:crypto';
import assert from 'node:assert/strict';

// ---------- 工具 ----------

/** base64url 无 padding(对齐 Java Base64.getUrlEncoder().withoutPadding()) */
const b64u = (buf) => Buffer.from(buf).toString('base64url');
const b64uDecode = (s) => Buffer.from(s, 'base64url');

const randomBytes = (n) => sodium.randombytes_buf(n);

/**
 * HKDF-SHA256 对齐 libsodium crypto_kdf_hkdf_sha256(salt=null → zero-length salt)
 *
 * libsodium 文档:
 *   - salt = NULL → zero-length salt
 *   - info = NULL → zero-length info
 *   - L = outlen bytes
 *
 * Node crypto.subtle.deriveKey HKDF:用 null/empty buffer 即可。
 */
async function hkdfSha256(ikm, salt, info, outlen = 32) {
  const ikmKey = await crypto.subtle.importKey(
    'raw',
    ikm,
    'HKDF',
    false,
    ['deriveBits'],
  );
  const bits = await crypto.subtle.deriveBits(
    {
      name: 'HKDF',
      hash: 'SHA-256',
      salt: salt ?? new Uint8Array(0),
      info: info ?? new Uint8Array(0),
    },
    ikmKey,
    outlen * 8,
  );
  return new Uint8Array(bits);
}

/** AES-256-GCM encrypt */
async function aesGcmEncrypt(key, nonce, plaintext, aad) {
  const ck = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['encrypt']);
  const params = {
    name: 'AES-GCM',
    iv: nonce,
    additionalData: aad ?? new Uint8Array(0),
    tagLength: 128,
  };
  const ct = await crypto.subtle.encrypt(params, ck, plaintext);
  return new Uint8Array(ct);
}

/** AES-256-GCM decrypt */
async function aesGcmDecrypt(key, nonce, ciphertext, aad) {
  const ck = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['decrypt']);
  const params = {
    name: 'AES-GCM',
    iv: nonce,
    additionalData: aad ?? new Uint8Array(0),
    tagLength: 128,
  };
  const pt = await crypto.subtle.decrypt(params, ck, ciphertext);
  return new Uint8Array(pt);
}

// ---------- 算法实现(对齐 Kotlin EnvelopeEncryptor) ----------

/**
 * §5.4 加密步骤
 * @returns {{ payload: Uint8Array, envelope: object }}
 */
async function envelopeEncrypt({ mySecretKey, recipients, plaintext, aad }) {
  assert(recipients.length > 0, 'recipients list must not be empty');
  assert(aad && aad.length > 0, 'aad must not be blank');

  // Step 1: 随机 DEK
  const dek = randomBytes(32);

  // Step 2: 对每个 recipient 包裹 DEK
  const encryptedDeks = {};
  for (const r of recipients) {
    assert.equal(r.publicKey.length, 32, `recipient ${r.deviceId} pubkey must be 32B`);
    const shared = sodium.crypto_scalarmult(mySecretKey, r.publicKey);
    const wrapKey = await hkdfSha256(shared, null, new TextEncoder().encode(r.deviceId), 32);
    const wrapNonce = randomBytes(12);
    const wrapped = await aesGcmEncrypt(wrapKey, wrapNonce, dek, null);
    const combined = new Uint8Array(wrapNonce.length + wrapped.length);
    combined.set(wrapNonce, 0);
    combined.set(wrapped, wrapNonce.length);
    encryptedDeks[r.deviceId] = b64u(combined);
  }

  // Step 3+4
  const ctNonce = randomBytes(12);
  const ciphertext = await aesGcmEncrypt(dek, ctNonce, plaintext, new TextEncoder().encode(aad));

  // Step 5
  const envelope = {
    v: 1,
    encrypted_deks: encryptedDeks,
    ct_nonce: b64u(ctNonce),
    ciphertext: b64u(ciphertext),
    aad,
  };

  // Step 6
  const payload = new TextEncoder().encode(JSON.stringify(envelope));
  return { payload, envelope };
}

/**
 * §5.4 解密步骤
 */
async function envelopeDecrypt({ mySecretKey, myDeviceId, senderPublicKey, payload, expectedAad }) {
  assert.equal(mySecretKey.length, 32, 'my priv must be 32B');
  assert.equal(senderPublicKey.length, 32, 'sender pub must be 32B');
  const envelope = JSON.parse(new TextDecoder().decode(payload));
  assert.equal(envelope.aad, expectedAad, `AAD mismatch: got '${envelope.aad}' want '${expectedAad}'`);
  const wrappedB64 = envelope.encrypted_deks[myDeviceId];
  assert(wrappedB64, `no envelope entry for device ${myDeviceId}`);
  const combined = b64uDecode(wrappedB64);
  assert(combined.length >= 12 + 16, `wrapped DEK too short: ${combined.length}`);
  const wrapNonce = combined.subarray(0, 12);
  const wrapped = combined.subarray(12);
  const shared = sodium.crypto_scalarmult(mySecretKey, senderPublicKey);
  const wrapKey = await hkdfSha256(shared, null, new TextEncoder().encode(myDeviceId), 32);
  const dek = await aesGcmDecrypt(wrapKey, wrapNonce, wrapped, null);
  const ctNonce = b64uDecode(envelope.ct_nonce);
  const ciphertext = b64uDecode(envelope.ciphertext);
  return aesGcmDecrypt(dek, ctNonce, ciphertext, new TextEncoder().encode(expectedAad));
}

// ---------- Test fixtures ----------

function newKeypair() {
  const kp = sodium.crypto_kx_keypair();
  return { privateKey: kp.privateKey, publicKey: kp.publicKey };
}

// 用 crypto_kx 是因为 libsodium-wrappers 直接包装;X25519 公私钥对可直接生成:
function newX25519Keypair() {
  const priv = randomBytes(32);
  // clamp per RFC 7748
  priv[0] &= 248;
  priv[31] &= 127;
  priv[31] |= 64;
  const pub = sodium.crypto_scalarmult_base(priv);
  return { priv, pub };
}

// ---------- 测试用例 ----------

const RESULTS = [];

async function runTest(name, fn) {
  const start = Date.now();
  try {
    await fn();
    RESULTS.push({ name, status: 'PASS', ms: Date.now() - start });
    console.log(`  ✓ ${name} (${Date.now() - start}ms)`);
  } catch (e) {
    RESULTS.push({ name, status: 'FAIL', ms: Date.now() - start, error: e.message });
    console.error(`  ✗ ${name} — ${e.message}`);
  }
}

async function main() {
  await sodium.ready;

  console.log('M4.5-A.1 envelope self-test\n');

  // 1. 单 recipient round-trip
  await runTest('1. single recipient round-trip', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const plaintext = new TextEncoder().encode('你好张三,这是来自 muse 的私语');
    const aad = 'messages|abc-123';
    const { payload } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob-device-uuid', publicKey: bob.pub }],
      plaintext,
      aad,
    });
    const decrypted = await envelopeDecrypt({
      mySecretKey: bob.priv,
      myDeviceId: 'bob-device-uuid',
      senderPublicKey: alice.pub,
      payload,
      expectedAad: aad,
    });
    assert.equal(new TextDecoder().decode(decrypted), '你好张三,这是来自 muse 的私语');
  });

  // 2. 多 recipient — alice 推送给 bob + carol,双方都能解
  await runTest('2. multi-recipient both can decrypt', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const carol = newX25519Keypair();
    const plaintext = new TextEncoder().encode('team-shared-secret-xyz');
    const aad = 'team|room-42';
    const { payload } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [
        { deviceId: 'bob', publicKey: bob.pub },
        { deviceId: 'carol', publicKey: carol.pub },
      ],
      plaintext,
      aad,
    });
    const ptBob = await envelopeDecrypt({
      mySecretKey: bob.priv,
      myDeviceId: 'bob',
      senderPublicKey: alice.pub,
      payload,
      expectedAad: aad,
    });
    const ptCarol = await envelopeDecrypt({
      mySecretKey: carol.priv,
      myDeviceId: 'carol',
      senderPublicKey: alice.pub,
      payload,
      expectedAad: aad,
    });
    assert.equal(new TextDecoder().decode(ptBob), 'team-shared-secret-xyz');
    assert.equal(new TextDecoder().decode(ptCarol), 'team-shared-secret-xyz');
  });

  // 3. AAD mismatch 拒绝
  await runTest('3. AAD mismatch rejected', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const { payload } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob', publicKey: bob.pub }],
      plaintext: new TextEncoder().encode('x'),
      aad: 'collection-A|key-1',
    });
    await assert.rejects(
      envelopeDecrypt({
        mySecretKey: bob.priv,
        myDeviceId: 'bob',
        senderPublicKey: alice.pub,
        payload,
        expectedAad: 'collection-B|key-2',
      }),
    );
  });

  // 4. device 不在 recipient list → 拒绝
  await runTest('4. recipient not in list rejected', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const eve = newX25519Keypair();
    const { payload } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob', publicKey: bob.pub }],
      plaintext: new TextEncoder().encode('only-for-bob'),
      aad: 'k|v',
    });
    await assert.rejects(
      envelopeDecrypt({
        mySecretKey: eve.priv,
        myDeviceId: 'eve',
        senderPublicKey: alice.pub,
        payload,
        expectedAad: 'k|v',
      }),
      /no envelope entry/,
    );
  });

  // 5. 篡改 ciphertext → AES-GCM tag 校验拒绝
  await runTest('5. tampered ciphertext rejected', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const { payload, envelope } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob', publicKey: bob.pub }],
      plaintext: new TextEncoder().encode('integrity-check'),
      aad: 'k|v',
    });
    // 翻转 ciphertext 第一个字节
    const tampered = b64uDecode(envelope.ciphertext);
    tampered[0] ^= 0xff;
    const tamperedEnvelope = { ...envelope, ciphertext: b64u(tampered) };
    const tamperedPayload = new TextEncoder().encode(JSON.stringify(tamperedEnvelope));
    await assert.rejects(
      envelopeDecrypt({
        mySecretKey: bob.priv,
        myDeviceId: 'bob',
        senderPublicKey: alice.pub,
        payload: tamperedPayload,
        expectedAad: 'k|v',
      }),
    );
  });

  // 6. 同一明文加密两次 envelope 不一致(DEK + nonce 都随机)
  await runTest('6. encrypt twice is non-deterministic', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const aad = 'k|v';
    const plaintext = new TextEncoder().encode('same-plaintext');
    const r1 = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob', publicKey: bob.pub }],
      plaintext,
      aad,
    });
    const r2 = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob', publicKey: bob.pub }],
      plaintext,
      aad,
    });
    assert.notEqual(b64u(r1.payload), b64u(r2.payload), 'envelopes should differ');
    // 但都能解出同一明文
    const p1 = await envelopeDecrypt({
      mySecretKey: bob.priv,
      myDeviceId: 'bob',
      senderPublicKey: alice.pub,
      payload: r1.payload,
      expectedAad: aad,
    });
    const p2 = await envelopeDecrypt({
      mySecretKey: bob.priv,
      myDeviceId: 'bob',
      senderPublicKey: alice.pub,
      payload: r2.payload,
      expectedAad: aad,
    });
    assert.equal(new TextDecoder().decode(p1), 'same-plaintext');
    assert.equal(new TextDecoder().decode(p2), 'same-plaintext');
  });

  // 7. ECDH 对称性:shared(privA, pubB) == shared(privB, pubA)
  await runTest('7. ECDH symmetric shared secret', async () => {
    const a = newX25519Keypair();
    const b = newX25519Keypair();
    const s1 = sodium.crypto_scalarmult(a.priv, b.pub);
    const s2 = sodium.crypto_scalarmult(b.priv, a.pub);
    assert.equal(b64u(s1), b64u(s2));
  });

  // 8. HKDF RFC 5869 Case 3(salt=空 + info=空 + IKM=0x0b*22 → OKM)
  //    对齐 Kotlin 端 Hkdf.derive(salt=null, info=null) 调用语义
  await runTest('8. HKDF RFC 5869 Case 3 (salt=null)', async () => {
    const ikm = new Uint8Array(22).fill(0x0b);
    const salt = null;
    const info = new Uint8Array(0);
    // RFC 5869 Case 3 expected OKM(42B):
    //   8da4e775a563c18f715f802a063c5a31
    //   b8a11f5c5ee1879ec3454e5f3c738d2d
    //   9d201395faa4b61a96c8
    const expected = Buffer.from(
      '8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8',
      'hex',
    );
    const okm = await hkdfSha256(ikm, salt, info, 42);
    assert.equal(b64u(okm), b64u(expected));
  });

  // 9. wire format 字段顺序对齐 Kotlin JSON(用真实 envelope 打印)
  await runTest('9. wire format JSON field names match Kotlin', async () => {
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const { envelope } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob-device-uuid', publicKey: bob.pub }],
      plaintext: new TextEncoder().encode('schema-check'),
      aad: 'collection|key',
    });
    // Kotlin EncryptedPayload 字段顺序 + 类型:
    //   v: Int = 1
    //   encrypted_deks: Map<String, String>
    //   ct_nonce: String
    //   ciphertext: String
    //   aad: String
    assert.equal(envelope.v, 1);
    assert.equal(typeof envelope.encrypted_deks, 'object');
    assert.equal(typeof envelope.encrypted_deks['bob-device-uuid'], 'string');
    assert.equal(typeof envelope.ct_nonce, 'string');
    assert.equal(typeof envelope.ciphertext, 'string');
    assert.equal(envelope.aad, 'collection|key');
    // base64url 不含 +/= padding
    assert(!/[\+/=]/.test(envelope.ct_nonce), 'ct_nonce must be base64url no-padding');
    assert(!/[\+/=]/.test(envelope.ciphertext), 'ciphertext must be base64url no-padding');
    assert(!/[\+/=]/.test(envelope.encrypted_deks['bob-device-uuid']), 'encrypted_deks must be base64url no-padding');
  });

  // 总结
  const passed = RESULTS.filter((r) => r.status === 'PASS').length;
  const failed = RESULTS.filter((r) => r.status === 'FAIL').length;
  console.log(`\n${passed} pass / ${failed} fail`);
  if (process.argv.includes('--json')) {
    console.log('\n--- sample envelope (--json) ---');
    const alice = newX25519Keypair();
    const bob = newX25519Keypair();
    const { envelope } = await envelopeEncrypt({
      mySecretKey: alice.priv,
      recipients: [{ deviceId: 'bob-device-uuid', publicKey: bob.pub }],
      plaintext: new TextEncoder().encode('Hello Muse'),
      aad: 'messages|abc-123',
    });
    console.log(JSON.stringify(envelope, null, 2));
  }
  process.exit(failed > 0 ? 1 : 0);
}

main().catch((e) => {
  console.error('FATAL:', e);
  process.exit(1);
});

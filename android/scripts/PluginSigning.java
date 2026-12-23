// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PluginSigning — 插件 manifest Ed25519 密钥生成与签名工具（JDK 17 单文件运行）
//
// 用法（在 Muse/android 下）:
//   java scripts/PluginSigning.java keygen ../secrets/plugin-signing-ed25519.key
//   java scripts/PluginSigning.java sign <artifact.so> ../secrets/plugin-signing-ed25519.key <plugin-manifest.json>
//
// 说明:
//   - keygen 输出 pubkey hex（需同步 pin 到 HostApiModule）并把 seed 写入 gitignored 的 secrets/
//   - sign 按 VerifyUtil 契约填写 artifact.sha256 / ed25519_sig（对 sha256 raw 32 字节签名）
//     / ed25519_pubkey / size_bytes
//   - 私钥只留在 keyfile，绝不入库

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public class PluginSigning {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
        }
        switch (args[0]) {
            case "keygen":
                if (args.length != 2) usage();
                keygen(args[1]);
                break;
            case "sign":
                if (args.length != 4) usage();
                sign(args[1], args[2], args[3]);
                break;
            default:
                usage();
        }
    }

    private static void usage() {
        System.err.println("Usage:");
        System.err.println("  java PluginSigning.java keygen <keyfile>");
        System.err.println("  java PluginSigning.java sign <artifact> <keyfile> <manifest.json>");
        System.exit(2);
    }

    private static void keygen(String keyfile) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = kpg.generateKeyPair();
        String pubHex = hex(last32(kp.getPublic().getEncoded()));
        String seedHex = hex(last32(kp.getPrivate().getEncoded()));
        Path p = Paths.get(keyfile);
        if (p.getParent() != null) {
            Files.createDirectories(p.getParent());
        }
        String content = "# Muse plugin signing key — DO NOT COMMIT\n"
            + "pubkey=" + pubHex + "\n"
            + "seed=" + seedHex + "\n";
        Files.write(p, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        System.out.println("pubkey=" + pubHex);
        System.out.println("keyfile=" + p.toAbsolutePath());
    }

    private static void sign(String artifact, String keyfile, String manifestPath) throws Exception {
        Map<String, String> kv = new HashMap<>();
        for (String line : Files.readAllLines(Paths.get(keyfile), StandardCharsets.UTF_8)) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int i = line.indexOf('=');
            if (i > 0) kv.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
        }
        String pubHex = kv.get("pubkey");
        String seedHex = kv.get("seed");
        if (pubHex == null || seedHex == null) {
            throw new IllegalStateException("keyfile must contain pubkey= and seed=");
        }

        byte[] data = Files.readAllBytes(Paths.get(artifact));
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);

        KeyFactory kf = KeyFactory.getInstance("Ed25519");
        PrivateKey priv = kf.generatePrivate(
            new EdECPrivateKeySpec(NamedParameterSpec.ED25519, unhex(seedHex)));
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(priv);
        sig.update(hash);
        String sigHex = hex(sig.sign());

        Path mp = Paths.get(manifestPath);
        String json = new String(Files.readAllBytes(mp), StandardCharsets.UTF_8);
        json = replaceField(json, "sha256", hex(hash));
        json = replaceField(json, "ed25519_sig", sigHex);
        json = replaceField(json, "ed25519_pubkey", pubHex);
        json = replaceField(json, "size_bytes", String.valueOf(data.length));
        Files.write(mp, json.getBytes(StandardCharsets.UTF_8));

        System.out.println("signed artifact=" + artifact + " size=" + data.length);
        System.out.println("sha256=" + hex(hash));
        System.out.println("ed25519_sig=" + sigHex);
        System.out.println("ed25519_pubkey=" + pubHex);
    }

    private static String replaceField(String json, String field, String value) {
        String pattern = "(\"" + field + "\"\\s*:\\s*)(\"[^\"]*\"|-?[0-9]+)";
        String rep = "$1" + ("size_bytes".equals(field) ? value : "\"" + value + "\"");
        String out = json.replaceAll(pattern, rep);
        if (out.equals(json)) {
            throw new IllegalStateException("field not found or unchanged: " + field);
        }
        return out;
    }

    private static byte[] last32(byte[] b) {
        return Arrays.copyOfRange(b, b.length - 32, b.length);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}

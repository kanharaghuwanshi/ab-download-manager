import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;

/**
 * Makes the signed update.json of a release (D-046, docs/RELEASE.md). Run with the JDK, nothing to install:
 *   java UpdateManifest.java keygen <private key file>                       prints the public key for the app
 *   java UpdateManifest.java sign <private key file> <version> <date> <notes.md> <page url> <download url prefix> <installer.exe> <update.json>
 *   java UpdateManifest.java verify <public key> <update.json>                prints the manifest
 */
class UpdateManifest {
    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "" : args[0]) {
            case "keygen" -> keygen(Path.of(args[1]));
            case "sign" -> sign(args);
            case "verify" -> verify(args[1], Path.of(args[2]));
            default -> throw new IllegalArgumentException("keygen | sign | verify");
        }
    }

    static void keygen(Path file) throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        // CREATE_NEW: never overwrite a key, installed apps trust only the old one
        Files.writeString(file, Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()), StandardOpenOption.CREATE_NEW);
        System.out.println(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
    }

    static void sign(String[] a) throws Exception {
        Path installer = Path.of(a[7]);
        String name = installer.getFileName().toString();
        if (!a[2].matches("\\d+\\.\\d+\\.\\d+(-[0-9A-Za-z.-]+)?")) throw new IllegalArgumentException("bad version " + a[2]);
        if (!name.contains(a[2])) throw new IllegalArgumentException(name + " is not version " + a[2]);
        byte[] bytes = Files.readAllBytes(installer);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String json = "{\"schema\":1,\"version\":" + q(a[2]) + ",\"channel\":\"stable\",\"date\":" + q(a[3])
                + ",\"notes\":" + q(Files.readString(Path.of(a[4]))) + ",\"pageUrl\":" + q(a[5])
                + ",\"packages\":[{\"platform\":\"windows\",\"arch\":\"x64\",\"kind\":\"installer\",\"name\":" + q(name)
                + ",\"url\":" + q(a[6] + "/" + name) + ",\"size\":" + bytes.length + ",\"sha256\":" + q(sha) + "}]}";
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        byte[] key = Base64.getDecoder().decode(Files.readString(Path.of(a[1])).trim());
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(key)));
        signature.update(payload);
        Base64.Encoder base64 = Base64.getEncoder();
        Files.writeString(Path.of(a[8]), "{\"payload\":\"" + base64.encodeToString(payload)
                + "\",\"signature\":\"" + base64.encodeToString(signature.sign()) + "\"}\n");
    }

    static void verify(String publicKey, Path file) throws Exception {
        String[] parts = Files.readString(file).split("\"");
        byte[] payload = Base64.getDecoder().decode(parts[3]);
        Signature signature = Signature.getInstance("Ed25519");
        signature.initVerify(KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey))));
        signature.update(payload);
        if (!signature.verify(Base64.getDecoder().decode(parts[7]))) throw new SignatureException("update.json is not signed with the key of the app");
        System.out.println(new String(payload, StandardCharsets.UTF_8));
    }

    static String q(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
}

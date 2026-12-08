import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.util.Base64;
import java.util.Properties;

/**
 * Sovereign module signing tool.
 *
 * Signs a Sovereign-native module zip with the dedicated module
 * signing key (NEVER the APK release key) and prints the catalog
 * fields to publish in sovereign-modules' repo.json:
 *
 *   "signature": {
 *     "algorithm": "SHA256withRSA",
 *     "value": "<base64 signature over the exact zip bytes>",
 *     "signer": "<sha-256 hex of the signing public key>"
 *   }
 *
 * The signature covers the exact zip bytes the store serves, so a
 * repacked or tampered zip fails verification in the app and loses
 * the "Signed by Sovereign" badge.
 *
 * Usage:
 *   java SignModule.java --props <module-signing.properties> --cert
 *       Print the signer fingerprint and the Base64 public key
 *       (the pair pinned in the app).
 *   java SignModule.java --props <module-signing.properties> sign <module.zip>
 *       Print the "signature" JSON fragment for the catalog.
 *   java SignModule.java --props <module-signing.properties> verify <module.zip> <signature-base64>
 *       Self-check a signature against this keystore's key: OK / FAIL.
 *   java SignModule.java --props <module-signing.properties> sign-file <file>
 *       Print a detached signature document for ANY file's exact
 *       bytes (used for revocations.json -> revocations.json.sig):
 *       { "algorithm": ..., "value": ..., "signer": ... } on one line.
 *   java SignModule.java --props <module-signing.properties> verify-file <file> <signature-base64>
 *       Same check as verify, named for non-zip files.
 *
 * The properties file mirrors keystore.properties:
 *   storeFile, storePassword, keyAlias, keyPassword.
 * It is gitignored and must never be committed.
 */
public class SignModule {

    private static String sha256Hex(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        String propsPath = null;
        String mode = null;
        String zipPath = null;
        String sigArg = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--props" -> propsPath = args[++i];
                case "--cert" -> mode = "cert";
                case "sign" -> { mode = "sign"; zipPath = args[++i]; }
                case "verify" -> { mode = "verify"; zipPath = args[++i]; sigArg = args[++i]; }
                case "sign-file" -> { mode = "sign-file"; zipPath = args[++i]; }
                case "verify-file" -> { mode = "verify"; zipPath = args[++i]; sigArg = args[++i]; }
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (propsPath == null || mode == null) {
            System.err.println("usage: SignModule --props <properties> (--cert | sign <zip> | verify <zip> <sig> | sign-file <file> | verify-file <file> <sig>)");
            System.exit(2);
        }

        Properties props = new Properties();
        try (InputStream in = new FileInputStream(propsPath)) {
            props.load(in);
        }
        String storeFile = props.getProperty("storeFile");
        char[] storePassword = props.getProperty("storePassword").toCharArray();
        String keyAlias = props.getProperty("keyAlias");
        char[] keyPassword = props.getProperty("keyPassword", props.getProperty("storePassword")).toCharArray();

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(storeFile)) {
            ks.load(in, storePassword);
        }
        PrivateKey privateKey = (PrivateKey) ks.getKey(keyAlias, keyPassword);
        Certificate cert = ks.getCertificate(keyAlias);
        PublicKey publicKey = cert.getPublicKey();
        String fingerprint = sha256Hex(publicKey.getEncoded());

        switch (mode) {
            case "cert" -> {
                System.out.println("signer fingerprint (SHA-256 of public key): " + fingerprint);
                System.out.println("public key (Base64, X.509 SubjectPublicKeyInfo):");
                System.out.println(Base64.getEncoder().encodeToString(publicKey.getEncoded()));
            }
            case "sign" -> {
                byte[] zipBytes = Files.readAllBytes(Path.of(zipPath));
                Signature signer = Signature.getInstance("SHA256withRSA");
                signer.initSign(privateKey);
                signer.update(zipBytes);
                String value = Base64.getEncoder().encodeToString(signer.sign());
                System.out.println("\"signature\": {");
                System.out.println("  \"algorithm\": \"SHA256withRSA\",");
                System.out.println("  \"value\": \"" + value + "\",");
                System.out.println("  \"signer\": \"" + fingerprint + "\"");
                System.out.println("}");
            }
            case "sign-file" -> {
                byte[] fileBytes = Files.readAllBytes(Path.of(zipPath));
                Signature fileSigner = Signature.getInstance("SHA256withRSA");
                fileSigner.initSign(privateKey);
                fileSigner.update(fileBytes);
                String fileValue = Base64.getEncoder().encodeToString(fileSigner.sign());
                System.out.println(
                    "{\"algorithm\": \"SHA256withRSA\", \"value\": \"" + fileValue +
                    "\", \"signer\": \"" + fingerprint + "\"}"
                );
            }
            case "verify" -> {
                byte[] zipBytes = Files.readAllBytes(Path.of(zipPath));
                Signature verifier = Signature.getInstance("SHA256withRSA");
                verifier.initVerify(publicKey);
                verifier.update(zipBytes);
                boolean ok = verifier.verify(Base64.getDecoder().decode(sigArg));
                System.out.println(ok ? "OK" : "FAIL");
                if (!ok) System.exit(1);
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
import com.android.apksig.ApkSigner;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.List;

/** Android apksig owns APK parsing, digest construction, signing and verification.
 *  This JCA bridge only transports the public signing request and its signed response.
 *  The release private key stays on the maintainer's machine. */
public final class OfflineSigner {
    private static final class KeyReference implements PrivateKey {
        public String getAlgorithm() { return "RSA"; }
        public String getFormat() { return null; }
        public byte[] getEncoded() { return null; }
    }
    public static final class Bridge extends Provider {
        public Bridge() {
            super("FoldOffline", "1.0", "External signing for Nuvio Fold");
            put("Signature.SHA256withRSA", ExternalSignature.class.getName());
            put("Signature.SHA256withRSA SupportedKeyClasses", KeyReference.class.getName());
        }
    }
    private static X509Certificate cert;
    private static byte[] response;
    private static byte[] request;
    public static final class ExternalSignature extends SignatureSpi {
        private final ByteArrayOutputStream payload = new ByteArrayOutputStream();
        protected void engineInitSign(PrivateKey ref) throws InvalidKeyException {
            if (!(ref instanceof KeyReference)) throw new InvalidKeyException("Unsupported key");
            payload.reset();
        }
        protected void engineUpdate(byte b) { payload.write(b); }
        protected void engineUpdate(byte[] data, int off, int len) { payload.write(data, off, len); }
        protected byte[] engineSign() throws SignatureException {
            if (request != null) throw new SignatureException("Expected one v2 signing request");
            request = payload.toByteArray();
            if (response == null) throw new RequestReady();
            try {
                Signature verifier = Signature.getInstance("SHA256withRSA", "SunRsaSign");
                verifier.initVerify(cert);
                verifier.update(request);
                if (!verifier.verify(response)) throw new SignatureException("Response does not match this build");
            } catch (GeneralSecurityException e) {
                throw new SignatureException(e);
            }
            return response;
        }
        protected void engineInitVerify(PublicKey k) throws InvalidKeyException { throw new InvalidKeyException(); }
        protected boolean engineVerify(byte[] sig) { throw new UnsupportedOperationException(); }
        protected Object engineGetParameter(String name) { throw new UnsupportedOperationException(); }
        protected void engineSetParameter(String name, Object value) { throw new UnsupportedOperationException(); }
    }
    private static class RequestReady extends RuntimeException {}
    public static void main(String[] args) throws Exception {
        if (args.length != 3 && args.length != 4) throw new IllegalArgumentException("cert input output [response]");
        try (var in = Files.newInputStream(Path.of(args[0]))) {
            cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        cert.checkValidity();
        if (args.length == 4) response = Base64.getDecoder().decode(Files.readString(Path.of(args[3])).trim());
        Security.insertProviderAt(new Bridge(), 1);
        var config = new ApkSigner.SignerConfig.Builder("fold", new KeyReference(), List.of(cert)).build();
        var signer = new ApkSigner.Builder(List.of(config))
            .setInputApk(new File(args[1])).setOutputApk(new File(args[2]))
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false)
            .setV4SigningEnabled(false).build();
        try {
            signer.sign();
            if (response == null || request == null) throw new SignatureException("Missing offline response");
        } catch (Exception e) {
            if (response != null || request == null) throw e;
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            if (!(cause instanceof RequestReady)) throw e;
            Files.deleteIfExists(Path.of(args[2]));
            System.out.println("FOLD_SIGN_REQUEST " + Base64.getEncoder().encodeToString(request));
        }
    }
}

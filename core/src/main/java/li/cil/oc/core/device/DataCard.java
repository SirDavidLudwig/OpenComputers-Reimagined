package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

public final class DataCard implements Component.DeviceInfo {
    private static final int LIMIT = 1 << 20;
    private final int tier;
    private final SecureRandom random = new SecureRandom();

    private DataCard(int tier) { this.tier = tier; }

    public static Component<DataCard> create(int tier) {
        if (tier < 1 || tier > 3) throw new IllegalArgumentException("invalid tier");
        var methods = new HashMap<String,Callback<DataCard>>();
        methods.put("getLimit", direct("Maximum input bytes", 32, (d,c,a) -> new Object[]{LIMIT}));
        methods.put("encode64", direct("Encode Base64",32,(d,c,a) -> one(Base64.getEncoder().encode(data(c,a,0.2,0.005)))));
        methods.put("decode64", direct("Decode Base64",32,(d,c,a) -> one(Base64.getMimeDecoder().decode(data(c,a,0.2,0.005)))));
        methods.put("crc32", direct("CRC-32 checksum",32,(d,c,a) -> {
            var crc = new CRC32();
            crc.update(data(c,a,0.2,0.005));
            return one(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((int)crc.getValue()).array());
        }));
        methods.put("deflate", direct("Compress with zlib",4,(d,c,a) -> {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DeflaterOutputStream(bytes)) { out.write(data(c,a,6,0.1)); }
            return one(bytes.toByteArray());
        }));
        methods.put("inflate", direct("Decompress zlib",4,(d,c,a) -> {
            try (var in = new InflaterInputStream(new ByteArrayInputStream(data(c,a,6,0.1)))) {
                return one(bounded(in.readNBytes(LIMIT + 1)));
            } catch (IOException invalid) { throw new IllegalArgumentException("invalid compressed data"); }
        }));
        methods.put("md5", direct("MD5 digest",8,(d,c,a) -> d.hash(data(c,a,1,0.01),a,"MD5","HmacMD5")));
        methods.put("sha256", direct("SHA-256 digest",4,(d,c,a) -> d.hash(data(c,a,6,0.1),a,"SHA-256","HmacSHA256")));
        if (tier >= 2) {
            methods.put("encrypt", direct("AES-128 CBC encryption",8,(d,c,a) -> crypt(c,a,Cipher.ENCRYPT_MODE)));
            methods.put("decrypt", direct("AES-128 CBC decryption",8,(d,c,a) -> crypt(c,a,Cipher.DECRYPT_MODE)));
            methods.put("random", direct("Generate 1 to 1024 random bytes",4,(d,c,a) -> {
                int len = a.checkInteger(0);
                if (len < 1 || len > 1024) throw new IllegalArgumentException("invalid length");
                charge(c,6 + len * 0.1);
                byte[] bytes = new byte[len];
                d.random.nextBytes(bytes);
                return one(bytes);
            }));
        }
        if (tier == 3) {
            methods.put("generateKeyPair", direct("Generate EC public and private keys",1,(d,c,a) -> {
                int bits = a.isDefined(0) ? a.checkInteger(0) : 384;
                if (bits != 256 && bits != 384) throw new IllegalArgumentException("invalid key length");
                charge(c,10);
                var generator = KeyPairGenerator.getInstance("EC");
                generator.initialize(bits,d.random);
                var pair = generator.generateKeyPair();
                return new Object[]{pair.getPublic().getEncoded(),pair.getPrivate().getEncoded()};
            }));
            methods.put("deserializeKey", direct("Restore an encoded EC key",8,(d,c,a) -> {
                byte[] bytes = data(c,a,1,0.01);
                return switch (a.checkString(1)) {
                    case "ec-public" -> one(publicKey(bytes).getEncoded());
                    case "ec-private" -> one(privateKey(bytes).getEncoded());
                    default -> throw new IllegalArgumentException("unknown key type");
                };
            }));
            methods.put("ecdh", direct("Derive shared secret",1,(d,c,a) -> {
                charge(c,10);
                var exchange = KeyAgreement.getInstance("ECDH");
                exchange.init(privateKey(a.checkByteArray(0)));
                exchange.doPhase(publicKey(a.checkByteArray(1)),true);
                return one(exchange.generateSecret());
            }));
            methods.put("ecdsa", direct("Sign or verify data",1,(d,c,a) -> {
                byte[] msg = data(c,a,10,0.1);
                var signature = Signature.getInstance("SHA256withECDSA");
                if (a.isDefined(2)) {
                    signature.initVerify(publicKey(a.checkByteArray(1)));
                    signature.update(msg);
                    return one(signature.verify(bounded(a.checkByteArray(2))));
                }
                signature.initSign(privateKey(a.checkByteArray(1)),d.random);
                signature.update(msg);
                return one(signature.sign());
            }));
        }
        return new Component<>(new ComponentType<>("data",methods),new DataCard(tier));
    }

    private static Callback<DataCard> direct(String doc, int limit, Callback.Handler<DataCard> fn) {
        return new Callback<>(doc,limit,Callback.Access.METHOD,fn);
    }

    private static Object[] one(Object value) { return new Object[]{value}; }

    private static byte[] bounded(byte[] bytes) {
        if (bytes.length > LIMIT) throw new IllegalArgumentException("data size limit exceeded");
        return bytes;
    }

    private static void charge(CallContext c, double cost) {
        if (!c.consumeEnergy(cost)) throw new IllegalStateException("not enough energy");
    }

    private static byte[] data(CallContext c, Arguments a, double base, double rate) {
        byte[] bytes = bounded(a.checkByteArray(0));
        charge(c,base + rate * bytes.length);
        if (bytes.length > 8192) c.pause(20);
        return bytes;
    }

    private Object[] hash(byte[] data, Arguments a, String digest, String algorithm) throws GeneralSecurityException {
        if (tier == 1 || !a.isDefined(1)) return one(MessageDigest.getInstance(digest).digest(data));
        var mac = Mac.getInstance(algorithm);
        mac.init(new SecretKeySpec(bounded(a.checkByteArray(1)),algorithm));
        return one(mac.doFinal(data));
    }

    private static Object[] crypt(CallContext c, Arguments a, int mode) throws GeneralSecurityException {
        byte[] data = data(c,a,1,0.01), key = a.checkByteArray(1), iv = a.checkByteArray(2);
        if (key.length != 16 || iv.length != 16) throw new IllegalArgumentException("expected 16-byte key and IV");
        var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(mode,new SecretKeySpec(key,"AES"),new IvParameterSpec(iv));
        return one(cipher.doFinal(data));
    }

    private static PublicKey publicKey(byte[] bytes) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(bounded(bytes)));
    }

    private static PrivateKey privateKey(byte[] bytes) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(bounded(bytes)));
    }

    @Override public Map<String,String> deviceInfo() {
        return Map.of("class","processor","description","Data processor card","product","SC0"+tier+"D","vendor","S.C. Ltd.");
    }
}

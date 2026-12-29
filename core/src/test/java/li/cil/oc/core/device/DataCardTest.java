package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class DataCardTest implements CallContext {
    private int pause;
    private double energy = 1e9;
    public boolean signal(String name, Object... args) { return false; }
    public void pause(int ticks) { pause = ticks; }
    public boolean consumeEnergy(double cost) {
        if (cost > energy) return false;
        energy -= cost;
        return true;
    }

    @Test void binaryResultsAndTiers() throws Exception {
        var basic = DataCard.create(1);
        assertThrows(NoSuchMethodException.class, () -> basic.invoke("random",this,1));
        assertEquals(1048576,basic.invoke("getLimit",this)[0]);
        var hex = HexFormat.of();
        assertEquals("2639f4cb",hex.formatHex((byte[])basic.invoke("crc32",this,"123456789")[0]));
        assertEquals("900150983cd24fb0d6963f7d28e17f72",hex.formatHex((byte[])basic.invoke("md5",this,"abc")[0]));
        var card = DataCard.create(2);
        assertThrows(NoSuchMethodException.class, () -> card.invoke("generateKeyPair",this));
        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
                hex.formatHex((byte[])card.invoke("sha256",this,"The quick brown fox jumps over the lazy dog","key")[0]));
        var key = card.invoke("random",this,16)[0];
        var iv = card.invoke("random",this,16)[0];
        var msg = new byte[]{0,-1,0,5};
        var encoded = card.invoke("encrypt",this,msg,key,iv)[0];
        assertArrayEquals(msg,(byte[])card.invoke("decrypt",this,encoded,key,iv)[0]);
        assertThrows(IllegalArgumentException.class, () -> card.invoke("encrypt",this,msg,key,"bad"));
        assertThrows(IllegalArgumentException.class, () -> card.invoke("random",this,0));
        assertEquals(1024,((byte[])card.invoke("random",this,1024)[0]).length);
    }

    @Test void chargesAndBoundsExpansion() throws Exception {
        var card = DataCard.create(3);
        double before = energy;
        var compressed = card.invoke("deflate",this,new byte[8193])[0];
        assertEquals(before-6-819.3,energy,1e-6);
        assertEquals(20,pause);
        assertArrayEquals(new byte[8193],(byte[])card.invoke("inflate",this,compressed)[0]);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var stream = new java.util.zip.DeflaterOutputStream(bytes)) { stream.write(new byte[1048577]); }
        assertThrows(IllegalArgumentException.class, () -> card.invoke("inflate",this,bytes.toByteArray()));
        before = energy;
        assertThrows(IllegalArgumentException.class, () -> card.invoke("encode64",this,new byte[1048577]));
        assertEquals(before,energy);
        energy = 0;
        assertThrows(IllegalStateException.class, () -> card.invoke("random",this,1));
    }

    @Test void keysInteroperateAfterSerialization() throws Exception {
        var card = DataCard.create(3);
        var pair = card.invoke("generateKeyPair",this);
        var other = card.invoke("generateKeyPair",this,384);
        assertArrayEquals((byte[])card.invoke("ecdh",this,pair[1],other[0])[0],
                (byte[])card.invoke("ecdh",this,other[1],pair[0])[0]);
        var key = card.invoke("deserializeKey",this,pair[0],"ec-public")[0];
        var sig = card.invoke("ecdsa",this,"message",pair[1])[0];
        assertEquals(true,card.invoke("ecdsa",this,"message",key,sig)[0]);
        assertEquals(false,card.invoke("ecdsa",this,"different",key,sig)[0]);
        assertThrows(IllegalArgumentException.class, () -> card.invoke("generateKeyPair",this,128));
        assertThrows(IllegalArgumentException.class, () -> card.invoke("deserializeKey",this,key,"unknown"));
    }
}

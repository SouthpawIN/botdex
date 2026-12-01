package ai.nousresearch.hermes.va;

import java.io.ByteArrayOutputStream;

/** Minimal RIFF/WAVE wrapper: 16-bit mono PCM, whatever rate the recorder ran at. */
final class Wav {
    static byte[] build(byte[] pcm, int rate) {
        int dataLen = pcm.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(dataLen + 44);
        w(out, "RIFF"); le32(out, 36 + dataLen); w(out, "WAVE");
        w(out, "fmt "); le32(out, 16); le16(out, 1); le16(out, 1);
        le32(out, rate); le32(out, rate * 2); le16(out, 2); le16(out, 16);
        w(out, "data"); le32(out, dataLen);
        out.write(pcm, 0, dataLen);
        return out.toByteArray();
    }
    private static void w(ByteArrayOutputStream o, String s) {
        for (int i = 0; i < s.length(); i++) o.write(s.charAt(i));
    }
    private static void le32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff); o.write((v >> 8) & 0xff); o.write((v >> 16) & 0xff); o.write((v >> 24) & 0xff);
    }
    private static void le16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff); o.write((v >> 8) & 0xff);
    }
}

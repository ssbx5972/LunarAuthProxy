package com.lunarauth.proxy;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.GeneralSecurityException;

/**
 * 到目标服务器的“一条链路”。
 *
 * 客户端侧永远是明文；服务端侧在 EncryptionResponse 之后切成 AES/CFB8。
 * 读写方向各用独立的 Cipher，因为 CFB8 是有状态的。
 */
public final class TargetLink {
    private final InputStream rawIn;
    private final OutputStream rawOut;
    private final Object writeLock = new Object();

    private volatile InputStream in;
    private volatile OutputStream out;
    private volatile boolean encrypted;

    public TargetLink(Socket socket) throws IOException {
        this.rawIn = socket.getInputStream();
        this.rawOut = socket.getOutputStream();
        this.in = new BufferedInputStream(rawIn);
        this.out = new BufferedOutputStream(rawOut);
    }

    public InputStream in() {
        return in;
    }

    public boolean isEncrypted() {
        return encrypted;
    }

    public void write(byte[] frame) throws IOException {
        synchronized (writeLock) {
            Proto.writeFrame(out, frame);
        }
    }

    public void flush() throws IOException {
        synchronized (writeLock) {
            out.flush();
        }
    }

    public void enableEncryption(byte[] sharedSecret) throws GeneralSecurityException, IOException {
        synchronized (writeLock) {
            out.flush();

            Cipher encrypt = Crypto.newCfb8(true, sharedSecret);
            Cipher decrypt = Crypto.newCfb8(false, sharedSecret);

            // 注意先 flush，再用 rawOut，避免把缓冲区里的明文包进新 Cipher。
            out = new BufferedOutputStream(new CipherOutputStream(rawOut, encrypt));
            // in 可能已经把密文预读进 BufferedInputStream，所以包在当前 in 外面。
            in = new BufferedInputStream(new CipherInputStream(in, decrypt));
            encrypted = true;
        }
    }
}

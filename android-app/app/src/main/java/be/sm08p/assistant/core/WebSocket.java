package be.sm08p.assistant.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** A small WebSocket client (RFC 6455), so the app needs no library. */
final class WebSocket {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_MESSAGE = 32 * 1024 * 1024;
    private static final char[] BASE64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final SecureRandom random = new SecureRandom();

    /** Connects. Home Assistant pings every minute, so silence for longer means trouble. */
    WebSocket(URI uri) throws IOException {
        boolean secure = "https".equals(uri.getScheme());
        int port = uri.getPort() > 0 ? uri.getPort() : secure ? 443 : 80;
        Socket plain = new Socket();
        Socket used = plain;
        try {
            plain.connect(new InetSocketAddress(uri.getHost(), port), 10000);
            plain.setTcpNoDelay(true);
            plain.setSoTimeout(15000);
            if (secure) {
                SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(plain, uri.getHost(), port, true);
                used = tls;
                checkName(tls);
                tls.startHandshake();
            }
            socket = used;
            in = new DataInputStream(new BufferedInputStream(used.getInputStream(), 16384));
            out = used.getOutputStream();
            handshake(uri, port, secure);
            used.setSoTimeout(90000);
        } catch (IOException | RuntimeException e) {
            used.close();
            throw e;
        }
    }

    /** Makes the handshake fail when the certificate belongs to another address. */
    private static void checkName(SSLSocket tls) throws IOException {
        SSLParameters parameters = tls.getSSLParameters();
        try {
            // Exists since Android 7. Reflection, so the app also builds against an older SDK.
            SSLParameters.class.getMethod("setEndpointIdentificationAlgorithm", String.class)
                    .invoke(parameters, "HTTPS");
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot check the certificate", e);
        }
        tls.setSSLParameters(parameters);
    }

    private void handshake(URI uri, int port, boolean secure) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = base64(nonce);
        String host = uri.getHost() + (port == (secure ? 443 : 80) ? "" : ":" + port);
        out.write(("GET " + uri.getRawPath() + " HTTP/1.1\r\nHost: " + host
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: " + key
                + "\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(UTF8));
        out.flush();
        String status = readLine();
        boolean accepted = false;
        for (String line = readLine(); !line.isEmpty(); line = readLine()) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).equalsIgnoreCase("Sec-WebSocket-Accept")) {
                accepted = line.substring(colon + 1).trim().equals(acceptFor(key));
            }
        }
        if (!status.contains(" 101") || !accepted) {
            throw new IOException("No Home Assistant at this address (" + status + ")");
        }
    }

    private String readLine() throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != '\n') {
            if (c < 0 || line.length() > 8192) {
                throw new IOException("Connection closed");
            }
            if (c != '\r') {
                line.append((char) c);
            }
        }
        return line.toString();
    }

    private static String acceptFor(String key) {
        try {
            return base64(MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(UTF8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int left = data.length - i;
            int v = (data[i] & 0xFF) << 16 | (left > 1 ? (data[i + 1] & 0xFF) << 8 : 0)
                    | (left > 2 ? data[i + 2] & 0xFF : 0);
            sb.append(BASE64[v >> 18]).append(BASE64[v >> 12 & 63])
                    .append(left > 1 ? BASE64[v >> 6 & 63] : '=')
                    .append(left > 2 ? BASE64[v & 63] : '=');
        }
        return sb.toString();
    }

    /** Waits for the next text message. Throws when the connection is gone. */
    String read() throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            int first = in.readUnsignedByte();
            long length = in.readUnsignedByte() & 0x7F; // Servers do not mask.
            if (length == 126) {
                length = in.readUnsignedShort();
            } else if (length == 127) {
                length = in.readLong();
            }
            if (length < 0 || length + message.size() > MAX_MESSAGE) {
                throw new IOException("Message too long");
            }
            byte[] data = new byte[(int) length];
            in.readFully(data);
            int opcode = first & 0x0F;
            if (opcode == 8) {
                throw new IOException("Home Assistant closed the connection");
            } else if (opcode == 9) {
                write(10, data);
            } else if (opcode < 3) {
                message.write(data);
                if ((first & 0x80) != 0) {
                    return new String(message.toByteArray(), UTF8);
                }
            }
        }
    }

    void sendText(String text) throws IOException {
        write(1, text.getBytes(UTF8));
    }

    void sendBinary(byte[] data) throws IOException {
        write(2, data);
    }

    private void write(int opcode, byte[] data) throws IOException {
        int n = data.length;
        int header = n < 126 ? 2 : n < 65536 ? 4 : 10;
        byte[] frame = new byte[header + 4 + n];
        frame[0] = (byte) (0x80 | opcode);
        if (n < 126) {
            frame[1] = (byte) (0x80 | n);
        } else if (n < 65536) {
            frame[1] = (byte) (0x80 | 126);
            frame[2] = (byte) (n >> 8);
            frame[3] = (byte) n;
        } else {
            frame[1] = (byte) (0x80 | 127);
            for (int i = 0; i < 8; i++) {
                frame[2 + i] = (byte) ((long) n >> (56 - 8 * i));
            }
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        System.arraycopy(mask, 0, frame, header, 4);
        for (int i = 0; i < n; i++) {
            frame[header + 4 + i] = (byte) (data[i] ^ mask[i & 3]);
        }
        synchronized (out) {
            out.write(frame);
            out.flush();
        }
    }

    void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Already closed.
        }
    }
}

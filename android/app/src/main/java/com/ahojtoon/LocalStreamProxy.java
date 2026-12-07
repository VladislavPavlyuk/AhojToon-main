package com.ahojtoon;

import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.Locale;

public class LocalStreamProxy {
    private static final String TAG = "AhojProxy";
    private ServerSocket server;
    private volatile boolean running;
    private String remoteUrl;
    private Thread acceptThread;

    public int start(String remoteUrl) throws IOException {
        stop();
        this.remoteUrl = remoteUrl;
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        acceptThread = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "AhojProxy");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return server.getLocalPort();
    }

    public void stop() {
        running = false;
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
            server = null;
        }
    }

    private void acceptLoop() {
        while (running && server != null && !server.isClosed()) {
            Socket socket = null;
            try {
                socket = server.accept();
                final Socket client = socket;
                Thread worker = new Thread(new Runnable() {
                    public void run() {
                        handle(client);
                    }
                });
                worker.setDaemon(true);
                worker.start();
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "accept", e);
                }
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    private void handle(Socket client) {
        HttpURLConnection conn = null;
        InputStream remoteIn = null;
        try {
            client.setSoTimeout(30000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            String request = readHeaders(in);
            if (request.length() == 0) {
                return;
            }
            String range = headerValue(request, "Range");
            URL url = new URL(remoteUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "AhojToon/1.0");
            if (range != null && range.length() > 0) {
                conn.setRequestProperty("Range", range);
            }
            int status = conn.getResponseCode();
            if (status >= 400) {
                writeStatus(out, status, "Error");
                return;
            }
            String contentType = conn.getContentType();
            if (contentType == null || contentType.indexOf("text/html") >= 0) {
                contentType = "video/mp4";
            }
            long length = conn.getContentLength();
            String contentRange = conn.getHeaderField("Content-Range");
            StringBuilder sb = new StringBuilder();
            sb.append(status == 206 ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            sb.append("Content-Type: ").append(contentType).append("\r\n");
            sb.append("Accept-Ranges: bytes\r\n");
            sb.append("Connection: close\r\n");
            if (contentRange != null) {
                sb.append("Content-Range: ").append(contentRange).append("\r\n");
            }
            if (length >= 0) {
                sb.append("Content-Length: ").append(length).append("\r\n");
            }
            sb.append("\r\n");
            out.write(sb.toString().getBytes("US-ASCII"));
            remoteIn = conn.getInputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = remoteIn.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Exception e) {
            Log.w(TAG, "proxy", e);
        } finally {
            if (remoteIn != null) {
                try {
                    remoteIn.close();
                } catch (IOException ignored) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String readHeaders(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int last = 0;
        int c;
        while ((c = in.read()) != -1) {
            sb.append((char) c);
            if (sb.length() > 8192) {
                break;
            }
            if (last == '\n' && c == '\n') {
                break;
            }
            if (!(c == '\r')) {
                last = c;
            }
        }
        return sb.toString().replace("\r", "");
    }

    private static String headerValue(String headers, String name) {
        String needle = name.toLowerCase(Locale.US) + ":";
        String[] lines = headers.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.toLowerCase(Locale.US).indexOf(needle) == 0) {
                return line.substring(needle.length()).trim();
            }
        }
        return null;
    }

    private static void writeStatus(OutputStream out, int status, String msg) throws IOException {
        String body = "HTTP/1.1 " + status + " " + msg + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(body.getBytes("US-ASCII"));
    }
}

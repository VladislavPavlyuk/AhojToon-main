package com.ahojtoon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class QnapClient {
    public static final String LOCAL_HOST = "192.168.0.213";
    public static final String REMOTE_HOST = "nas.oieea.com";
    public static final int PORT = 8080;
    public static final String USER = BuildConfig.NAS_USER;
    public static final String PASSWORD = BuildConfig.NAS_PASSWORD;

    private static final String[] BASES = {
        "http://" + LOCAL_HOST + ":" + PORT,
        "http://" + REMOTE_HOST + ":" + PORT,
        "https://" + REMOTE_HOST
    };
    private static final int[] CONNECT_MS = { 2500, 8000, 8000 };

    private static final String EZ = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private static final Set<String> VIDEO_EXT = new HashSet<String>();
    private static final Set<String> SKIP = new HashSet<String>();

    static {
        String[] videos = {"mp4", "m4v", "3gp", "3gpp", "mov", "avi", "mkv", "mpg", "mpeg", "wmv", "asf", "flv", "ts", "m2ts", "mts", "webm", "vob"};
        for (int i = 0; i < videos.length; i++) {
            VIDEO_EXT.add(videos[i]);
        }
        String[] skip = {"@", "..", ".", "@Recycle", "#recycle", "@Recently-Snapshot", ".@__thumb", ".@upload_cache", "@tmp", ".DS_Store"};
        for (int i = 0; i < skip.length; i++) {
            SKIP.add(skip[i]);
        }
    }

    private String base = BASES[0];
    private String sid;

    public synchronized String login() throws Exception {
        String body = "user=" + enc(USER) + "&pwd=" + enc(ezEncode(PASSWORD)) + "&serviceKey=1&service=1";
        Exception last = null;
        for (int i = 0; i < BASES.length; i++) {
            try {
                sid = loginAt(BASES[i], body, CONNECT_MS[i]);
                base = BASES[i];
                return sid;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("login");
    }

    private String loginAt(String root, String body, int connectMs) throws Exception {
        String xml = http("GET", root + "/cgi-bin/authLogin.cgi?" + body, null, connectMs, 12000);
        if (xmlTag(xml, "authSid").length() == 0) {
            xml = http("POST", root + "/cgi-bin/authLogin.cgi", body, connectMs, 12000);
        }
        if ("1".equals(xmlTag(xml, "need_2sv"))) {
            throw new Exception("2fa");
        }
        String passed = xmlTag(xml, "authPassed");
        String token = xmlTag(xml, "authSid");
        if (!"1".equals(passed) || token.length() == 0) {
            throw new Exception("login");
        }
        return token;
    }

    public synchronized List<NasItem> list(String path) throws Exception {
        ensureSid();
        try {
            return path == null || path.length() == 0 ? listShares() : listFolder(path);
        } catch (Exception e) {
            sid = null;
            ensureSid();
            return path == null || path.length() == 0 ? listShares() : listFolder(path);
        }
    }

    /**
     * One video anywhere under this folder, chosen by a stable hash of the path
     * so the cover does not change on every scroll. Direct files win; otherwise
     * a few subfolders are opened until a video shows up.
     */
    public String sampleVideo(String folder) throws Exception {
        return sampleVideo(folder, 0);
    }

    private String sampleVideo(String folder, int depth) throws Exception {
        if (folder == null || folder.length() == 0 || depth > 3) {
            return null;
        }
        List<NasItem> rows = list(folder);
        ArrayList<String> videos = new ArrayList<String>();
        ArrayList<String> subs = new ArrayList<String>();
        for (int i = 0; i < rows.size(); i++) {
            NasItem row = rows.get(i);
            if (row.folder) {
                subs.add(row.path);
            } else {
                videos.add(row.path);
            }
        }
        if (videos.size() > 0) {
            return videos.get(mix(folder) % videos.size());
        }
        if (subs.size() == 0) {
            return null;
        }
        int start = mix(folder) % subs.size();
        int tries = Math.min(subs.size(), 4);
        for (int n = 0; n < tries; n++) {
            String hit = sampleVideo(subs.get((start + n) % subs.size()), depth + 1);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static int mix(String value) {
        int h = 0;
        for (int i = 0; i < value.length(); i++) {
            h = h * 31 + value.charAt(i);
        }
        return h & 0x7fffffff;
    }

    private List<NasItem> listShares() throws Exception {
        String text = fm("func=get_tree&is_iso=0&node=share_root");
        JSONArray rows;
        try {
            rows = new JSONArray(text);
        } catch (Exception e) {
            JSONObject obj = new JSONObject(text);
            rows = obj.optJSONArray("datas");
            if (rows == null) {
                rows = new JSONArray();
            }
        }
        List<NasItem> out = new ArrayList<NasItem>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String name = row.optString("text", row.optString("filename", ""));
            String id = row.optString("id", "/" + name);
            if (name.length() == 0 || SKIP.contains(name) || name.indexOf("@Recently") == 0) {
                continue;
            }
            if ("recycle".equals(row.optString("iconCls")) || name.toLowerCase(Locale.US).indexOf("recycle") >= 0) {
                continue;
            }
            out.add(NasItem.folder(name, id));
        }
        Collections.sort(out, new Comparator<NasItem>() {
            public int compare(NasItem a, NasItem b) {
                int d = rankShare(a.name) - rankShare(b.name);
                return d != 0 ? d : a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private List<NasItem> listFolder(String path) throws Exception {
        List<JSONObject> rows = new ArrayList<JSONObject>();
        int start = 0;
        while (true) {
            String text = fm("func=get_list&is_iso=0&list_mode=all&path=" + enc(path)
                    + "&dir=ASC&limit=1000&sort=filename&start=" + start + "&hidden_file=0");
            JSONObject json = new JSONObject(text);
            int status = json.optInt("status", 1);
            if (status == 0 || status == 4) {
                throw new Exception("sid");
            }
            JSONArray datas = json.optJSONArray("datas");
            if (datas == null) {
                break;
            }
            for (int i = 0; i < datas.length(); i++) {
                rows.add(datas.getJSONObject(i));
            }
            int total = json.optInt("total", rows.size());
            start = rows.size();
            if (start >= total || datas.length() == 0) {
                break;
            }
        }
        List<NasItem> folders = new ArrayList<NasItem>();
        List<NasItem> videos = new ArrayList<NasItem>();
        for (int i = 0; i < rows.size(); i++) {
            JSONObject row = rows.get(i);
            String name = row.optString("filename", "");
            if (name.length() == 0 || name.charAt(0) == '.' || SKIP.contains(name)) {
                continue;
            }
            boolean isFolder = row.optInt("isfolder", 0) == 1 || "1".equals(row.optString("isfolder"));
            String itemPath = join(path, name);
            if (isFolder) {
                folders.add(NasItem.folder(name, itemPath));
            } else if (isVideo(name)) {
                videos.add(NasItem.video(name, itemPath));
            }
        }
        Comparator<NasItem> byName = new Comparator<NasItem>() {
            public int compare(NasItem a, NasItem b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        };
        Collections.sort(folders, byName);
        Collections.sort(videos, byName);
        folders.addAll(videos);
        return folders;
    }

    public synchronized String downloadUrl(String folder, String filename) {
        if (sid == null) {
            return null;
        }
        return base + "/cgi-bin/filemanager/utilRequest.cgi?func=download&sid=" + enc(sid)
                + "&isfolder=0&compress=0&source_total=1&source_path=" + encPath(folder)
                + "&source_file=" + enc(filename);
    }

    public synchronized String thumbUrl(String folder, String filename) {
        if (sid == null) {
            return null;
        }
        return base + "/cgi-bin/filemanager/utilRequest.cgi?func=get_thumb&sid=" + enc(sid)
                + "&path=" + encPath(folder) + "&name=" + enc(filename) + "&size=320";
    }

    /** File Station preview. Often a real frame, sometimes one shared icon for every video. */
    public byte[] fetchThumb(String folder, String filename) {
        return readImage(thumbUrlLoggedIn(folder, filename));
    }

    /**
     * Multimedia Console writes one frame per video into .@__thumb
     * (s800 / default prefixed onto the filename). A miss is HTML, not a JPEG.
     */
    public byte[] fetchStoredThumb(String folder, String filename) {
        String dir = folder == null || folder.length() == 0 ? "/.@__thumb" : folder + "/.@__thumb";
        String[] names = new String[] { "s800" + filename, "default" + filename };
        for (int i = 0; i < names.length; i++) {
            byte[] data = readImage(downloadUrlLoggedIn(dir, names[i]));
            if (isJpeg(data)) {
                return data;
            }
        }
        return null;
    }

    public String fileUrl(String folder, String filename) {
        return downloadUrlLoggedIn(folder, filename);
    }

    private String thumbUrlLoggedIn(String folder, String filename) {
        try {
            synchronized (this) {
                ensureSid();
                return thumbUrl(folder, filename);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private String downloadUrlLoggedIn(String folder, String filename) {
        try {
            synchronized (this) {
                ensureSid();
                return downloadUrl(folder, filename);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isJpeg(byte[] data) {
        return data != null && data.length > 800
                && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8;
    }

    private static byte[] readImage(String url) {
        if (url == null || url.length() == 0) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "AhojToon/1.0");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int cap = 2 * 1024 * 1024;
            int n;
            while (total < cap && (n = in.read(buf)) >= 0) {
                int take = Math.min(n, cap - total);
                bos.write(buf, 0, take);
                total += take;
            }
            in.close();
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void ensureSid() throws Exception {
        if (sid == null || sid.length() == 0) {
            login();
        }
    }

    private String fm(String query) throws Exception {
        return http("GET", base + "/cgi-bin/filemanager/utilRequest.cgi?" + query + "&sid=" + enc(sid), null, 8000, 25000);
    }

    private static int rankShare(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.equals("multimedia") || n.equals("video") || n.equals("videos") || n.equals("movies")) {
            return 0;
        }
        if (n.equals("public") || n.equals("home")) {
            return 1;
        }
        return 2;
    }

    public static boolean isVideo(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 1) {
            return false;
        }
        return VIDEO_EXT.contains(name.substring(dot + 1).toLowerCase(Locale.US));
    }

    public static String join(String parent, String name) {
        if (parent == null || parent.length() == 0) {
            return "/" + name;
        }
        if (parent.charAt(parent.length() - 1) == '/') {
            return parent + name;
        }
        return parent + "/" + name;
    }

    public static String dirname(String path) {
        int idx = path.lastIndexOf('/');
        if (idx <= 0) {
            return "";
        }
        return path.substring(0, idx);
    }

    public static String basename(String path) {
        int idx = path.lastIndexOf('/');
        return idx == -1 ? path : path.substring(idx + 1);
    }

    public static String displayName(String filename) {
        String name = filename;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.replace('_', ' ').replace('.', ' ');
    }

    private static String ezEncode(String src) {
        byte[] str = src.getBytes();
        StringBuilder out = new StringBuilder();
        int i = 0;
        int length = str.length;
        while (i < length) {
            int c1 = str[i] & 0xff;
            i++;
            if (i == length) {
                out.append(EZ.charAt(c1 >> 2));
                out.append(EZ.charAt((c1 & 0x3) << 4));
                out.append("==");
                break;
            }
            int c2 = str[i] & 0xff;
            i++;
            if (i == length) {
                out.append(EZ.charAt(c1 >> 2));
                out.append(EZ.charAt(((c1 & 0x3) << 4) | ((c2 & 0xF0) >> 4)));
                out.append(EZ.charAt((c2 & 0xF) << 2));
                out.append("=");
                break;
            }
            int c3 = str[i] & 0xff;
            i++;
            out.append(EZ.charAt(c1 >> 2));
            out.append(EZ.charAt(((c1 & 0x3) << 4) | ((c2 & 0xF0) >> 4)));
            out.append(EZ.charAt(((c2 & 0xF) << 2) | ((c3 & 0xC0) >> 6)));
            out.append(EZ.charAt(c3 & 0x3F));
        }
        return out.toString();
    }

    private static String xmlTag(String xml, String tag) {
        String open = "<" + tag + ">";
        int a = xml.indexOf(open);
        if (a < 0) {
            return "";
        }
        String rest = xml.substring(a + open.length());
        if (rest.startsWith("<![CDATA[")) {
            rest = rest.substring(9);
            int b = rest.indexOf("]]>");
            return b >= 0 ? rest.substring(0, b) : rest;
        }
        int b = rest.indexOf('<');
        return b >= 0 ? rest.substring(0, b) : rest;
    }

    private static String enc(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value;
        }
    }

    private static String encPath(String value) {
        return enc(value).replace("%2F", "/").replace("%2f", "/");
    }

    private static String http(String method, String url, String body, int connectTimeout, int readTimeout) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "AhojToon/1.0");
        conn.setRequestMethod(method);
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            OutputStream os = conn.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) {
            conn.disconnect();
            throw new Exception("HTTP " + code);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code);
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    public static class NasItem {
        public final String name;
        public final String path;
        public final boolean folder;

        private NasItem(String name, String path, boolean folder) {
            this.name = name;
            this.path = path;
            this.folder = folder;
        }

        public static NasItem folder(String name, String path) {
            return new NasItem(name, path, true);
        }

        public static NasItem video(String name, String path) {
            return new NasItem(name, path, false);
        }
    }
}

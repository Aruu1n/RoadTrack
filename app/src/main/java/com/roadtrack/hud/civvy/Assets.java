package com.roadtrack.hud.civvy;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * Copies folders the voice and the speech recognizer need as real files (they can't read
 * them from inside the APK). Done once per app version; takes a few seconds the first time.
 */
final class Assets {

    private Assets() {
    }

    /** Copies every listed asset under {@code prefix} to filesDir; returns filesDir/prefix. */
    static synchronized File unpack(Context ctx, String prefix) throws Exception {
        File root = ctx.getFilesDir();
        long version = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
        File marker = new File(root, prefix.replace('/', '_') + ".unpacked");
        File target = new File(root, prefix);
        if (marker.exists() && target.isDirectory() && readLong(marker) == version) return target;

        AssetManager am = ctx.getAssets();
        long t = System.currentTimeMillis();
        int n = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(am.open("asset-files.txt")))) {
            String line;
            byte[] buf = new byte[64 * 1024];
            while ((line = r.readLine()) != null) {
                if (!line.startsWith(prefix + "/")) continue;
                File out = new File(root, line);
                File dir = out.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("mkdir " + dir);
                try (InputStream in = am.open(line); OutputStream o = new FileOutputStream(out)) {
                    int k;
                    while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
                }
                n++;
            }
        }
        try (OutputStream o = new FileOutputStream(marker)) {
            o.write(Long.toString(version).getBytes());
        }
        Log.i("Civvy", "unpacked " + n + " files of " + prefix + " in " + (System.currentTimeMillis() - t) + " ms");
        return target;
    }

    private static long readLong(File f) {
        try (BufferedReader r = new BufferedReader(new java.io.FileReader(f))) {
            return Long.parseLong(r.readLine().trim());
        } catch (Exception e) {
            return -1;
        }
    }
}

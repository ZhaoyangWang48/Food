package com.yanxu.android;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.ImageView;
import java.io.*;

/** Runs in the separate test APK without the target application's Kotlin runtime. */
public class TicketShareReceiver extends Activity {
    public static final String EXTRA_OUTPUT_NAME = "com.yanxu.android.test.ticketOutputName";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        receive(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receive(intent);
    }

    private void receive(Intent intent) {
        String name = intent.getStringExtra(EXTRA_OUTPUT_NAME);
        if (name == null || !name.matches("received-ticket-[0-9a-f]{32}\\.png")) {
            throw new IllegalArgumentException("Missing or invalid nonce output filename");
        }
        Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri == null) throw new IllegalArgumentException("Missing shared URI");
        File temporary = null;
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException("Shared URI cannot be opened");
            byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
            byte[] data = bytes.toByteArray();
            byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
            if (data.length < png.length) throw new IOException("Incomplete PNG");
            for (int i = 0; i < png.length; i++) {
                if (data[i] != png[i]) throw new IOException("Not a PNG");
            }
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap == null) throw new IOException("Invalid PNG");
            temporary = File.createTempFile(name + ".", ".tmp", getFilesDir());
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(data);
                out.getFD().sync();
            }
            // Publish only after reading, decoding and closing the complete file, on the same filesystem.
            if (!temporary.renameTo(new File(getFilesDir(), name))) throw new IOException("Cannot publish received PNG");
            temporary = null;
            ImageView view = new ImageView(this); view.setImageBitmap(bitmap); view.setAdjustViewBounds(true); setContentView(view);
        } catch (IOException ex) { throw new IllegalStateException(ex); }
        finally { if (temporary != null) temporary.delete(); }
    }
}

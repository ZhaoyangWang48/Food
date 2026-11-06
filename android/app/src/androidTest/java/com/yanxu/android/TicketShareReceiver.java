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
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
            byte[] data = bytes.toByteArray();
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap == null) throw new IOException("Invalid PNG");
            try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "received-ticket.png"))) { out.write(data); }
            ImageView view = new ImageView(this); view.setImageBitmap(bitmap); view.setAdjustViewBounds(true); setContentView(view);
        } catch (IOException ex) { throw new IllegalStateException(ex); }
    }
}

package com.yanxu.android;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Process;
import android.util.Base64;
import android.widget.ImageView;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;

/** Runs in the separate test APK without the target application's Kotlin runtime. */
public class TicketShareReceiver extends Activity {
    public static final String EXTRA_OUTPUT_NAME = "com.yanxu.android.test.ticketOutputName";
    public static final String EXTRA_VERIFY = "com.yanxu.android.test.verifyShare";
    public static final String EXTRA_HASHES = "com.yanxu.android.test.shareHashes";
    public static final String EXTRA_UID = "com.yanxu.android.test.receiverUid";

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
        if (intent.getBooleanExtra(EXTRA_VERIFY, false)) {
            verifySharedStreams(intent);
            return;
        }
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

    private void verifySharedStreams(Intent intent) {
        ArrayList<Uri> streams = Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())
                ? intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                : new ArrayList<>(Collections.singletonList(intent.getParcelableExtra(Intent.EXTRA_STREAM)));
        Intent reply = new Intent().putExtra(EXTRA_UID, Process.myUid());
        try {
            if (streams == null || streams.isEmpty()) throw new IOException("Missing shared images");
            ArrayList<String> hashes = new ArrayList<>();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Uri uri : streams) {
                if (uri == null || !intent.getType().equals(getContentResolver().getType(uri)) ||
                        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED ||
                        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
                    throw new IOException("Incorrect image type or URI grant");
                }
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Unable to open the image");
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
                }
                hashes.add(Base64.encodeToString(digest.digest(), Base64.NO_WRAP));
            }
            setResult(RESULT_OK, reply.putStringArrayListExtra(EXTRA_HASHES, hashes));
        } catch (IOException | SecurityException | NoSuchAlgorithmException failure) {
            setResult(RESULT_CANCELED, reply.putExtra(Intent.EXTRA_TEXT, failure.toString()));
        }
        finish();
    }
}

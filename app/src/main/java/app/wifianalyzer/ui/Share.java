package app.wifianalyzer.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import app.wifianalyzer.R;
import app.wifianalyzer.core.Redact;
import app.wifianalyzer.data.Prefs;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;

/** Sharing and exporting, with an offer to mask identifying details first. */
public final class Share {
    private Share() { }

    /** Shares text; asks whether to mask MAC, IP, network names and coordinates when that setting is on. */
    public static void text(Context c, String body, Collection<String> names) {
        if (!Prefs.redact(c)) { send(c, body); return; }
        new AlertDialog.Builder(c).setTitle(R.string.share_title).setMessage(R.string.share_redact_question)
                .setPositiveButton(R.string.share_masked, (d, w) -> send(c, Redact.text(body, names)))
                .setNeutralButton(R.string.share_full, (d, w) -> send(c, body))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private static void send(Context c, String body) {
        String s = body.length() > 200_000 ? body.substring(0, 200_000) : body;
        c.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, s), c.getString(R.string.share)));
    }

    /** Writes text to a document the user created (CSV export). Returns false on failure. */
    public static boolean write(Context c, Uri to, String body, boolean bom) {
        try (OutputStream o = c.getContentResolver().openOutputStream(to, "wt")) {
            if (o == null) return false;
            // A UTF-8 byte order mark lets Excel open Chinese CSV correctly.
            if (bom) o.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            o.write(body.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}

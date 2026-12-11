package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.Log;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;

/**
 * KHANDAQ (MSG-17, 10.12.2026): photos with a caption of web addresses in the chat with Amina in the made-up demo world
 * (AirDemoWorld), debug builds only, for the links of a caption on an emulator, where no contact can send one and a
 * photo sent to one goes nowhere, as none of them is in toxcore. Started with adb on a world that is seeded already
 * (AirDemoWorldActivity with the extra {@code captions}), it draws a picture, keeps it as a file that is here, and
 * writes the newest rows of her chat as a photo with a caption a second after it is written: ours, delivered, then
 * hers. The rows go with the world on "clear".
 * <p>
 * KHANDAQ (MSG-06, 10.12.2026): with the extra {@code bare} as well, the two photos come without a caption, for Copy
 * Photo of the menu of a message (AirPhotoCopy), which a photo without words offers.
 */
final class AirDemoCaptions
{
    static final String TAG = "trifa.AirDemoCaptions";
    static final String EXTRA = "captions";
    /** KHANDAQ (MSG-06): the photos without their captions. */
    static final String EXTRA_BARE = "bare";
    /**
     * Cases of docs/LINKS.md section 16 in one caption: an address that ends before a colon, one in brackets with a
     * pair of its own, a mail address and a domain without a scheme.
     */
    static final String CAPTION = "https://example.com/page: and (https://example.org/a_(b)), me@example.com"
                                  + " example.net/x";
    private static final String NAME = "harbour-at-noon.jpg";
    private static final long MINUTE = 60_000L;

    private AirDemoCaptions()
    {
    }

    static void request(final Context context, final boolean bare)
    {
        final Context app = context.getApplicationContext();
        new Thread(() -> run(app, bare), "air-demo-captions").start();
    }

    private static void run(final Context app, final boolean bare)
    {
        try
        {
            final OrmaDatabase db = TrifaToxService.orma;
            if (db == null || db.selectFromFriendList().tox_public_key_stringEq(AirDemoWorld.KEY_AMINA).toList()
                                .isEmpty())
            {
                Log.w(TAG, "refused: seed the demo world first (world store)");
                return;
            }
            final File dir = new File(app.getFilesDir(), "demo_captions");
            if (!dir.isDirectory() && !dir.mkdirs())
            {
                Log.w(TAG, "refused: no folder");
                return;
            }
            final File photo = new File(dir, NAME);
            if (!draw(photo))
            {
                Log.w(TAG, "failed: the photo was not written");
                return;
            }
            // The newest rows of her chat, so that the list of chats says them. A caption is the text that comes
            // within 5 s after its photo (ChatCaptionHelper.is_caption_pair).
            final long timeMs = System.currentTimeMillis() - 2 * MINUTE;
            insertPhoto(db, AirDemoWorld.KEY_AMINA, photo, true, timeMs);
            if (!bare)
            {
                insertCaption(db, AirDemoWorld.KEY_AMINA, CAPTION, true, timeMs + 1_000L);
            }
            insertPhoto(db, AirDemoWorld.KEY_AMINA, photo, false, timeMs + MINUTE);
            if (!bare)
            {
                insertCaption(db, AirDemoWorld.KEY_AMINA, CAPTION, false, timeMs + MINUTE + 1_000L);
            }
            AirRepository.requestRefreshNow();
            Log.i(TAG, bare ? "done: two photos without words in the chat with Amina, ours and hers"
                            : "done: two photos with their captions in the chat with Amina, ours and hers");
        }
        catch (Throwable e)
        {
            Log.e(TAG, "failed: " + e, e);
        }
    }

    /** A made-up picture, a sky over a ground: nobody's photo. */
    private static boolean draw(final File photo) throws IOException
    {
        final Bitmap picture = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        try
        {
            picture.eraseColor(0xFF78A0C8);
            final Paint paint = new Paint();
            paint.setColor(0xFF28503C);
            new Canvas(picture).drawRect(0f, 600f, 1200f, 900f, paint);
            try (OutputStream out = new FileOutputStream(photo))
            {
                if (!picture.compress(Bitmap.CompressFormat.JPEG, 85, out))
                {
                    return false;
                }
            }
        }
        finally
        {
            picture.recycle();
        }
        return photo.length() > 0L;
    }

    /** Here, as a file is kept once its transfer ended: ours, delivered, or hers. */
    private static void insertPhoto(final OrmaDatabase db, final String key, final File photo, final boolean ours,
                                    final long timeMs)
    {
        final FileDB f = new FileDB();
        f.kind = 0;
        f.direction = ours ? 1 : 0;
        f.tox_public_key_string = key;
        f.path_name = photo.getParent();
        f.file_name = photo.getName();
        f.filesize = photo.length();
        f.is_in_VFS = false;
        final long fileId = db.insertIntoFileDB(f);
        final Message m = row(key, ours, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filetransfer_id = -1;
        m.filedb_id = fileId;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.ft_accepted = true;
        m.filename_fullpath = photo.getAbsolutePath();
        m.text = photo.getName() + "\n" + photo.length() + " bytes";
        db.insertIntoMessage(m);
    }

    private static void insertCaption(final OrmaDatabase db, final String key, final String text, final boolean ours,
                                      final long timeMs)
    {
        final Message m = row(key, ours, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.state = 1;
        m.text = text;
        db.insertIntoMessage(m);
    }

    /** A row as AirDemoWorld writes one, nothing to acknowledge or wake: ours delivered, or hers. */
    private static Message row(final String key, final boolean ours, final long timeMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = key;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.msg_version = 0;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        m.sent_timestamp = timeMs;
        m.is_new = false;
        if (ours)
        {
            m.read = true;
            m.message_id = 1;
            m.resend_count = 1;
            m.sent_push = 1;
            m.rcvd_timestamp = timeMs + 2_000L;
        }
        else
        {
            m.read = false;
            m.rcvd_timestamp = timeMs;
        }
        return m;
    }
}

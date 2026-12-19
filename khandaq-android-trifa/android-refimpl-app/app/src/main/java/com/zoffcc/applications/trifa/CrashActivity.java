/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.KhandaqSupport;
import org.khandaq.messenger.R;

import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;

import com.zoffcc.applications.logging.Logging;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static com.zoffcc.applications.trifa.HelperGeneric.reset_audio_mode;


public class CrashActivity extends KqActivity implements Logging.AsyncResponse
{
    static final String TAG = "trifa.CrashActy";

    ImageView bug_button = null;
    ImageButton send_report_button_01 = null;
    Button send_report_button_02 = null;
    View CrashView = null;
    ProgressDialog progressDialog2 = null;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        // KHANDAQ (inbox 9639): a crash in this process goes to the system, never to another crash screen.
        CrashLoopGuard.inCrashScreen = true;
        Log.i(TAG, "onCreate");
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_crash);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        // --- make sure we reset the audio mode ---
        reset_audio_mode();
        try
        {
            AudioManager am2 = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            am2.setMode(AudioManager.MODE_NORMAL);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        // --- make sure we reset the audio mode ---

        CrashView = (View) this.findViewById(R.id.CrashView);
        CrashView.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View arg0, MotionEvent e)
            {
                try
                {
                    int action = e.getAction();
                    if (action == MotionEvent.ACTION_DOWN)
                    {
                        CrashView.setBackgroundColor(Color.parseColor("#ee0000"));
                        return true;
                    }
                    else
                    {
                        if (action == MotionEvent.ACTION_UP)
                        {
                            CrashView.setBackgroundColor(Color.parseColor("#FF9900"));
                            restart_app();
                            finish();
                            // android.os.Process.killProcess(android.os.Process.myPid());
                            // System.exit(0);
                            return true;
                        }
                    }
                }
                catch (Exception ex)
                {
                    ex.printStackTrace();
                }
                return false;
            }

        });


        send_report_button_01 = (ImageButton) this.findViewById(R.id.send_report_button_01);
        send_report_button_01.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent e)
            {
                try
                {
                    int action = e.getAction();
                    if (action == MotionEvent.ACTION_DOWN)
                    {
                        // send_report_button_01.setLeft(bug_button.getLeft() + 10);
                        // send_report_button_01.setTop(bug_button.getTop() + 10);
                        return false;
                    }
                    else
                    {
                        if (action == MotionEvent.ACTION_UP)
                        {
                            // send_report_button_01.setLeft(bug_button.getLeft() - 10);
                            // send_report_button_01.setTop(bug_button.getTop() - 10);
                            // -------- send report -------- //
                            try
                            {
                                progressDialog2 = ProgressDialog.show(CrashActivity.this, "", "reading crash info ...");

                                progressDialog2.setCanceledOnTouchOutside(false);
                                progressDialog2.setOnCancelListener(new DialogInterface.OnCancelListener()
                                {
                                    @Override
                                    public void onCancel(DialogInterface dialog)
                                    {
                                    }
                                });

                                // get logcat messages ----------------
                                Logging x = new Logging();
                                Logging.delegate = CrashActivity.this;
                                x.new PopulateLogcatAsyncTask(CrashActivity.this.getApplicationContext()).execute();
                                // get logcat messages ----------------

                            }
                            catch (Exception e_rep)
                            {
                                e_rep.printStackTrace();
                            }
                            // -------- send report -------- //
                            return false;
                        }
                    }
                }
                catch (Exception ex)
                {
                    ex.printStackTrace();
                }
                return false;
            }

        });


        send_report_button_02 = (Button) this.findViewById(R.id.send_report_button_02);
        send_report_button_02.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent e)
            {
                try
                {
                    int action = e.getAction();
                    if (action == MotionEvent.ACTION_DOWN)
                    {
                        // send_report_button_02.setLeft(bug_button.getLeft() + 10);
                        // send_report_button_02.setTop(bug_button.getTop() + 10);
                        return false;
                    }
                    else
                    {
                        if (action == MotionEvent.ACTION_UP)
                        {
                            // send_report_button_02.setLeft(bug_button.getLeft() - 10);
                            // send_report_button_02.setTop(bug_button.getTop() - 10);
                            // -------- send report -------- //
                            try
                            {
                                progressDialog2 = ProgressDialog.show(CrashActivity.this, "", "reading crash info ...");

                                progressDialog2.setCanceledOnTouchOutside(false);
                                progressDialog2.setOnCancelListener(new DialogInterface.OnCancelListener()
                                {
                                    @Override
                                    public void onCancel(DialogInterface dialog)
                                    {
                                    }
                                });

                                // get logcat messages ----------------
                                Logging x = new Logging();
                                Logging.delegate = CrashActivity.this;
                                x.new PopulateLogcatAsyncTask(CrashActivity.this.getApplicationContext()).execute();
                                // get logcat messages ----------------

                            }
                            catch (Exception e_rep)
                            {
                                e_rep.printStackTrace();
                            }
                            // -------- send report -------- //
                            return false;
                        }
                    }
                }
                catch (Exception ex)
                {
                    ex.printStackTrace();
                }
                return false;
            }

        });

        // ------- not working here -------
        send_report_button_01.setVisibility(View.GONE);
        send_report_button_02.setVisibility(View.GONE);
        // ------- not working here -------

        bug_button = (ImageView) this.findViewById(R.id.bugButton);
        bug_button.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View arg0, MotionEvent e)
            {
                try
                {
                    int action = e.getAction();
                    if (action == MotionEvent.ACTION_DOWN)
                    {
                        bug_button.setLeft(bug_button.getLeft() + 10);
                        bug_button.setTop(bug_button.getTop() + 10);
                        return true;
                    }
                    else
                    {
                        if (action == MotionEvent.ACTION_UP)
                        {
                            bug_button.setLeft(bug_button.getLeft() - 10);
                            bug_button.setTop(bug_button.getTop() - 10);
                            restart_app();
                            finish();
                            // android.os.Process.killProcess(android.os.Process.myPid());
                            // System.exit(0);
                            return true;
                        }
                    }
                }
                catch (Exception ex)
                {
                    ex.printStackTrace();
                }
                return false;
            }

        });
    }

    public void restart_app()
    {
        // KHANDAQ (beta 2026-11-20): started from this screen while it is in front. It was an alarm 300 ms later,
        // which fired after finish(), when the app had no window left: Android 14 and later refuse such a start
        // from the background ("Abort background activity starts"), so the tap closed this screen and the app
        // did not come back.
        final Intent intent = new Intent(getApplicationContext(), StartMainActivityWrapper.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
    }

    @Override
    public void processFinish(String output_part1)
    {
        String output = output_part1 + System.getProperty("line.separator") + System.getProperty("line.separator") +
                        "LastStackTrace:" + System.getProperty("line.separator") +
                        MainApplication.last_stack_trace_as_string;
        MainApplication.last_stack_trace_as_string = ""; // reset last stacktrace

        // KHANDAQ (audit 2026-08-20): app-private external storage, matching MainApplication's
        // save_error_msg(). Both used to write the app's whole logcat into /sdcard/trifa/crashes,
        // which any app with READ_EXTERNAL_STORAGE can read on Android 5-9. Kept in step
        // deliberately — the writer and this reader must agree on the directory, or crash reports
        // silently stop being found and attached.
        File externalPrivate = getExternalFilesDir(null);
        String DATA_DEBUG_DIR = new File(
            (externalPrivate != null ? externalPrivate.getAbsolutePath() : getFilesDir().getAbsolutePath())
            + "/crashes").toString();

        Log.i(TAG, "processFinish:DATA_DEBUG_DIR=" + DATA_DEBUG_DIR);

        String date = new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.GERMAN).format(new Date());
        String full_file_name = DATA_DEBUG_DIR + "/crash_" + date + ".txt";
        String full_file_name_suppl = DATA_DEBUG_DIR + "/crash_single.txt";
        String feedback_text = "If there is no file attached, please attach:\n" + full_file_name + "\nto this email.";

        Logging.writeToFile(output, CrashActivity.this, full_file_name);

        try
        {
            new Handler().post(new Runnable()
            {
                @Override
                public void run()
                {
                    progressDialog2.dismiss();
                }
            });
        }
        catch (Exception ee)
        {
        }

        try
        {
            Log.i(TAG, "processFinish:MainActivity.main_activity_s=" + MainActivity.main_activity_s);
            MainActivity.main_activity_s.sendEmailWithAttachment(this, KhandaqSupport.SUPPORT_EMAIL,
                                                                 getString(R.string.Aboutpage_0) + " (a:" + android.os.Build.VERSION.SDK_INT +
                                                                 ")", feedback_text, full_file_name,
                                                                 full_file_name_suppl);
        }
        catch (Exception ee3)
        {
        }

    }
}
package com.ahojtoon;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Random;

public class PlayerActivity extends Activity {
    private VideoView video;
    private View overlay;
    private TextView titleView;
    private TextView timeView;
    private TextView playBtn;
    private SeekBar seekBar;
    private final Handler handler = new Handler();
    private final LocalStreamProxy proxy = new LocalStreamProxy();
    private final ArrayList<String> urls = new ArrayList<String>();
    private final ArrayList<String> titles = new ArrayList<String>();
    private int index = 0;
    private boolean dragging = false;
    private boolean overlayVisible = true;
    private View mathGate;
    private TextView mathPrompt;
    private TextView mathEntry;
    private TextView mathHint;
    private MathQuiz quiz;
    private boolean mathOpen;
    private boolean starting;
    private final Random random = new Random();
    private final StringBuilder typed = new StringBuilder();
    private final Runnable hideOverlay = new Runnable() {
        public void run() {
            overlay.setVisibility(View.GONE);
            overlayVisible = false;
        }
    };
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!dragging && video.isPlaying()) {
                int pos = video.getCurrentPosition();
                int dur = video.getDuration();
                if (dur > 0) {
                    seekBar.setMax(dur);
                    seekBar.setProgress(pos);
                    timeView.setText(fmt(pos) + " / " + fmt(dur));
                }
            }
            handler.postDelayed(this, 500);
        }
    };
    private final Runnable playNext = new Runnable() {
        public void run() {
            if (isFinishing()) {
                return;
            }
            mathOpen = false;
            mathGate.setVisibility(View.GONE);
            index += 1;
            playCurrent();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LocaleHelper.apply(this);
        setContentView(R.layout.activity_player);

        video = (VideoView) findViewById(R.id.video);
        overlay = findViewById(R.id.overlay);
        titleView = (TextView) findViewById(R.id.title);
        timeView = (TextView) findViewById(R.id.time);
        playBtn = (TextView) findViewById(R.id.play);
        seekBar = (SeekBar) findViewById(R.id.seek);
        mathGate = findViewById(R.id.math_gate);
        mathPrompt = (TextView) findViewById(R.id.math_prompt);
        mathEntry = (TextView) findViewById(R.id.math_entry);
        mathHint = (TextView) findViewById(R.id.math_hint);
        mathGate.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
            }
        });
        findViewById(R.id.math_close).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.math_clear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                clearTyped();
            }
        });
        findViewById(R.id.math_ok).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                submitMath();
            }
        });
        wireDigit(R.id.math_d0, 0);
        wireDigit(R.id.math_d1, 1);
        wireDigit(R.id.math_d2, 2);
        wireDigit(R.id.math_d3, 3);
        wireDigit(R.id.math_d4, 4);
        wireDigit(R.id.math_d5, 5);
        wireDigit(R.id.math_d6, 6);
        wireDigit(R.id.math_d7, 7);
        wireDigit(R.id.math_d8, 8);
        wireDigit(R.id.math_d9, 9);

        parsePayload(getIntent().getStringExtra("payload"));
        if (urls.size() == 0) {
            Toast.makeText(this, getString(R.string.nothing_to_show), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        findViewById(R.id.close).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.rewind).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                bump(-15000);
            }
        });
        findViewById(R.id.forward).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                bump(15000);
            }
        });
        playBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                togglePlay();
            }
        });
        overlay.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggleOverlay();
            }
        });
        video.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    showOverlay(true);
                }
                return true;
            }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    timeView.setText(fmt(progress) + " / " + fmt(seekBar.getMax()));
                }
            }
            public void onStartTrackingTouch(SeekBar seekBar) {
                dragging = true;
                showOverlay(false);
            }
            public void onStopTrackingTouch(SeekBar seekBar) {
                dragging = false;
                video.seekTo(seekBar.getProgress());
                showOverlay(true);
            }
        });

        video.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            public void onPrepared(MediaPlayer mp) {
                starting = false;
                mp.setLooping(false);
                seekBar.setMax(mp.getDuration());
                video.start();
                playBtn.setText("❚❚");
                showOverlay(true);
            }
        });
        video.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            public void onCompletion(MediaPlayer mp) {
                if (mathOpen || starting) {
                    return;
                }
                if (index + 1 < urls.size()) {
                    playBtn.setText("▶");
                    showMath();
                } else {
                    playBtn.setText("▶");
                    showOverlay(false);
                }
            }
        });
        video.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            public boolean onError(MediaPlayer mp, int what, int extra) {
                Toast.makeText(PlayerActivity.this, getString(R.string.tablet_cant_play), Toast.LENGTH_LONG).show();
                return true;
            }
        });

        playCurrent();
        handler.post(tick);
    }

    private void parsePayload(String raw) {
        if (raw == null || raw.length() == 0) {
            return;
        }
        try {
            JSONObject json = new JSONObject(raw);
            JSONArray items = json.optJSONArray("items");
            String startUrl = json.optString("url", "");
            if (items != null && items.length() > 0) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject row = items.getJSONObject(i);
                    String url = row.optString("url", "");
                    if (url.length() == 0) {
                        continue;
                    }
                    if (url.equals(startUrl)) {
                        index = urls.size();
                    }
                    urls.add(url);
                    titles.add(row.optString("title", getString(R.string.cartoon_default)));
                }
            }
            if (urls.size() == 0 && startUrl.length() > 0) {
                urls.add(startUrl);
                titles.add(json.optString("title", getString(R.string.cartoon_default)));
            }
        } catch (Exception ignored) {
        }
    }

    private void wireDigit(int id, final int digit) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pushDigit(digit);
            }
        });
    }

    private void showMath() {
        quiz = MathQuiz.make(random);
        typed.setLength(0);
        mathPrompt.setText(quiz.prompt());
        mathEntry.setText("?");
        mathHint.setText("");
        mathOpen = true;
        handler.removeCallbacks(hideOverlay);
        handler.removeCallbacks(playNext);
        overlay.setVisibility(View.GONE);
        overlayVisible = false;
        mathGate.setVisibility(View.VISIBLE);
    }

    private void pushDigit(int digit) {
        if (!mathOpen || typed.length() >= 2) {
            return;
        }
        if (typed.length() == 1 && typed.charAt(0) == '0') {
            typed.setLength(0);
        }
        if (typed.length() == 0) {
            typed.append((char) ('0' + digit));
            paintTyped();
            return;
        }
        int value = typed.charAt(0) - '0';
        value = value * 10 + digit;
        if (value > 20) {
            return;
        }
        typed.append((char) ('0' + digit));
        paintTyped();
    }

    private void clearTyped() {
        if (!mathOpen) {
            return;
        }
        typed.setLength(0);
        paintTyped();
    }

    private void paintTyped() {
        mathEntry.setText(typed.length() == 0 ? "?" : typed.toString());
    }

    private void submitMath() {
        if (!mathOpen || quiz == null || typed.length() == 0) {
            return;
        }
        int value = 0;
        for (int i = 0; i < typed.length(); i++) {
            value = value * 10 + (typed.charAt(i) - '0');
        }
        if (value != quiz.answer) {
            typed.setLength(0);
            paintTyped();
            mathHint.setTextColor(Color.parseColor("#C45C26"));
            mathHint.setText(getString(R.string.retry));
            return;
        }
        mathOpen = false;
        mathHint.setTextColor(Color.parseColor("#1B7F3A"));
        mathHint.setText(getString(R.string.math_yes));
        handler.postDelayed(playNext, 500);
    }

    private void playCurrent() {
        if (index < 0 || index >= urls.size()) {
            return;
        }
        starting = true;
        titleView.setText(titles.get(index));
        try {
            int port = proxy.start(urls.get(index));
            Uri uri = Uri.parse("http://127.0.0.1:" + port + "/video.mp4");
            video.setVideoURI(uri);
            video.requestFocus();
        } catch (Exception e) {
            starting = false;
            Toast.makeText(this, getString(R.string.play_failed), Toast.LENGTH_LONG).show();
        }
    }

    private void togglePlay() {
        if (video.isPlaying()) {
            video.pause();
            playBtn.setText("▶");
            showOverlay(false);
        } else {
            video.start();
            playBtn.setText("❚❚");
            showOverlay(true);
        }
    }

    private void bump(int delta) {
        int next = video.getCurrentPosition() + delta;
        if (next < 0) {
            next = 0;
        }
        video.seekTo(next);
        showOverlay(true);
    }

    private void toggleOverlay() {
        if (overlayVisible) {
            overlay.setVisibility(View.GONE);
            overlayVisible = false;
            handler.removeCallbacks(hideOverlay);
        } else {
            showOverlay(true);
        }
    }

    private void showOverlay(boolean autoHide) {
        overlay.setVisibility(View.VISIBLE);
        overlayVisible = true;
        handler.removeCallbacks(hideOverlay);
        if (autoHide) {
            handler.postDelayed(hideOverlay, 4000);
        }
    }

    private static String fmt(int ms) {
        int total = ms / 1000;
        int m = total / 60;
        int s = total % 60;
        return (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (video != null && video.isPlaying()) {
            video.pause();
            playBtn.setText("▶");
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(hideOverlay);
        handler.removeCallbacks(playNext);
        proxy.stop();
        if (video != null) {
            video.stopPlayback();
        }
        super.onDestroy();
    }
}

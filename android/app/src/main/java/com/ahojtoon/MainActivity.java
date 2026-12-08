package com.ahojtoon;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Stack;

public class MainActivity extends Activity {
    private static final int[] FOLDER_COLORS = {0xFFFFD54A, 0xFFFF8A65, 0xFF81D4FA, 0xFFA5D6A7, 0xFFCE93D8, 0xFFFFAB91};
    private static final int[] VIDEO_COLORS = {0xFFFF6B8A, 0xFF7E6BFF, 0xFF26C6DA, 0xFF66BB6A, 0xFFFFA726, 0xFFEC407A};

    private final QnapClient client = new QnapClient();
    private ThumbLoader thumbs;
    private final Stack<String[]> stack = new Stack<String[]>();
    private final List<QnapClient.NasItem> items = new ArrayList<QnapClient.NasItem>();
    private String path = "";
    private String title = "";
    private String lastError = null;
    private TileAdapter adapter;
    private TextView titleView;
    private TextView backBtn;
    private TextView recentsTitle;
    private TextView emptyTitle;
    private TextView emptyText;
    private TextView errorOops;
    private TextView retryBtn;
    private LinearLayout recentsRow;
    private LinearLayout recentsBlock;
    private View loading;
    private View empty;
    private View errorBox;
    private TextView errorText;
    private GridView grid;
    private final TextView[] langButtons = new TextView[5];
    private int columns = 3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LocaleHelper.apply(this);
        setContentView(R.layout.activity_browse);

        title = getString(R.string.cartoons);
        titleView = (TextView) findViewById(R.id.header_title);
        backBtn = (TextView) findViewById(R.id.btn_back);
        recentsTitle = (TextView) findViewById(R.id.recents_title);
        recentsRow = (LinearLayout) findViewById(R.id.recents_row);
        recentsBlock = (LinearLayout) findViewById(R.id.recents_block);
        loading = findViewById(R.id.loading);
        empty = findViewById(R.id.empty);
        emptyTitle = (TextView) findViewById(R.id.empty_title);
        emptyText = (TextView) findViewById(R.id.empty_text);
        errorBox = findViewById(R.id.error_box);
        errorOops = (TextView) findViewById(R.id.error_oops);
        errorText = (TextView) findViewById(R.id.error_text);
        retryBtn = (TextView) findViewById(R.id.btn_retry);
        grid = (GridView) findViewById(R.id.grid);

        langButtons[0] = (TextView) findViewById(R.id.btn_lang_ru);
        langButtons[1] = (TextView) findViewById(R.id.btn_lang_uk);
        langButtons[2] = (TextView) findViewById(R.id.btn_lang_sk);
        langButtons[3] = (TextView) findViewById(R.id.btn_lang_de);
        langButtons[4] = (TextView) findViewById(R.id.btn_lang_en);
        for (int i = 0; i < LocaleHelper.LANGS.length; i++) {
            final String lang = LocaleHelper.LANGS[i];
            langButtons[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    switchLang(lang);
                }
            });
        }
        highlightLang();

        DisplayMetrics dm = getResources().getDisplayMetrics();
        columns = dm.widthPixels >= dp(1100) ? 4 : (dm.widthPixels >= dp(800) ? 3 : 2);
        grid.setNumColumns(columns);
        thumbs = new ThumbLoader(this, client, new Runnable() {
            public void run() {
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                renderRecents();
            }
        });
        adapter = new TileAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= items.size()) {
                    return;
                }
                onItem(items.get(position));
            }
        });

        backBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                goBack();
            }
        });
        findViewById(R.id.btn_home).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                open("", getString(R.string.cartoons), true);
            }
        });
        findViewById(R.id.btn_retry).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                open(path, title, false);
            }
        });

        open("", getString(R.string.cartoons), true);
    }

    @Override
    protected void onDestroy() {
        if (thumbs != null) {
            thumbs.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!stack.isEmpty()) {
            goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void goBack() {
        if (stack.isEmpty()) {
            return;
        }
        String[] prev = stack.pop();
        path = prev[0];
        title = prev[1];
        load();
    }

    private void open(String nextPath, String nextTitle, boolean reset) {
        if (!reset && (path != null)) {
            stack.push(new String[] { path, title });
        }
        if (reset) {
            stack.clear();
        }
        path = nextPath;
        title = nextTitle;
        load();
    }

    private void load() {
        if (path == null || path.length() == 0) {
            title = getString(R.string.cartoons);
        }
        titleView.setText(title);
        backBtn.setVisibility(stack.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        empty.setVisibility(View.GONE);
        loading.setVisibility(View.VISIBLE);
        grid.setVisibility(View.INVISIBLE);
        new LoadTask(path).execute();
        renderRecents();
    }

    private void onItem(QnapClient.NasItem item) {
        if (item.folder) {
            open(item.path, item.name, false);
        } else {
            play(item);
        }
    }

    private void play(QnapClient.NasItem item) {
        remember(item);
        JSONArray playlist = new JSONArray();
        String startUrl = null;
        try {
            for (int i = 0; i < items.size(); i++) {
                QnapClient.NasItem row = items.get(i);
                if (row.folder) {
                    continue;
                }
                String url = client.downloadUrl(QnapClient.dirname(row.path), QnapClient.basename(row.path));
                JSONObject obj = new JSONObject();
                obj.put("title", QnapClient.displayName(row.name));
                obj.put("url", url);
                playlist.put(obj);
                if (row.path.equals(item.path)) {
                    startUrl = url;
                }
            }
            JSONObject payload = new JSONObject();
            payload.put("title", QnapClient.displayName(item.name));
            payload.put("url", startUrl != null ? startUrl : client.downloadUrl(QnapClient.dirname(item.path), QnapClient.basename(item.path)));
            payload.put("items", playlist);
            Intent intent = new Intent(this, PlayerActivity.class);
            intent.putExtra("payload", payload.toString());
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.play_failed), Toast.LENGTH_LONG).show();
        }
    }

    private void remember(QnapClient.NasItem item) {
        try {
            SharedPreferences prefs = getSharedPreferences("ahojtoon", MODE_PRIVATE);
            JSONArray next = new JSONArray();
            JSONObject first = new JSONObject();
            first.put("name", item.name);
            first.put("path", item.path);
            next.put(first);
            JSONArray prev = new JSONArray(prefs.getString("recents", "[]"));
            for (int i = 0; i < prev.length() && next.length() < 8; i++) {
                JSONObject row = prev.getJSONObject(i);
                if (!item.path.equals(row.optString("path"))) {
                    next.put(row);
                }
            }
            prefs.edit().putString("recents", next.toString()).commit();
            renderRecents();
        } catch (Exception ignored) {
        }
    }

    private void renderRecents() {
        recentsRow.removeAllViews();
        if (path != null && path.length() > 0) {
            recentsBlock.setVisibility(View.GONE);
            return;
        }
        try {
            SharedPreferences prefs = getSharedPreferences("ahojtoon", MODE_PRIVATE);
            JSONArray recents = new JSONArray(prefs.getString("recents", "[]"));
            if (recents.length() == 0) {
                recentsBlock.setVisibility(View.GONE);
                return;
            }
            recentsBlock.setVisibility(View.VISIBLE);
            for (int i = 0; i < recents.length(); i++) {
                final JSONObject row = recents.getJSONObject(i);
                final String name = row.optString("name");
                final String itemPath = row.optString("path");
                FrameLayout card = new FrameLayout(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(210), dp(128));
                lp.rightMargin = dp(12);
                card.setLayoutParams(lp);
                card.setBackgroundDrawable(roundBg(colorFor(name, VIDEO_COLORS), dp(18)));

                ImageView shot = new ImageView(this);
                shot.setScaleType(ImageView.ScaleType.CENTER_CROP);
                card.addView(shot, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));

                TextView tv = new TextView(this);
                tv.setText(QnapClient.displayName(name));
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(16);
                tv.setMaxLines(2);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setGravity(Gravity.BOTTOM);
                tv.setPadding(dp(10), dp(8), dp(10), dp(8));
                tv.setBackgroundColor(0xB3000000);
                FrameLayout.LayoutParams textLp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT);
                textLp.gravity = Gravity.BOTTOM;
                card.addView(tv, textLp);

                card.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        play(QnapClient.NasItem.video(name, itemPath));
                    }
                });
                if (thumbs != null && itemPath.length() > 0) {
                    thumbs.bind(itemPath, shot, null, null);
                }
                recentsRow.addView(card);
            }
        } catch (Exception e) {
            recentsBlock.setVisibility(View.GONE);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundBg(int color, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radius);
        return gd;
    }

    private static int colorFor(String name, int[] palette) {
        int hash = 0;
        for (int i = 0; i < name.length(); i++) {
            hash = (hash + name.charAt(i) * (i + 3)) % 997;
        }
        return palette[hash % palette.length];
    }

    private void switchLang(String lang) {
        if (lang.equals(LocaleHelper.get(this))) {
            return;
        }
        LocaleHelper.set(this, lang);
        LocaleHelper.apply(this, lang);
        applyUiStrings();
        highlightLang();
        adapter.notifyDataSetChanged();
    }

    private void applyUiStrings() {
        if (path == null || path.length() == 0) {
            title = getString(R.string.cartoons);
        }
        titleView.setText(title);
        recentsTitle.setText(getString(R.string.recents));
        emptyTitle.setText(getString(R.string.empty_title));
        emptyText.setText(getString(R.string.empty_text));
        errorOops.setText(getString(R.string.error_oops));
        retryBtn.setText(getString(R.string.retry));
        if ("login".equals(lastError)) {
            errorText.setText(getString(R.string.error_login));
        } else if ("2fa".equals(lastError)) {
            errorText.setText(getString(R.string.error_2fa));
        } else if ("network".equals(lastError)) {
            errorText.setText(getString(R.string.error_network));
        }
    }

    private void highlightLang() {
        String current = LocaleHelper.get(this);
        for (int i = 0; i < LocaleHelper.LANGS.length; i++) {
            boolean on = LocaleHelper.LANGS[i].equals(current);
            langButtons[i].setSelected(on);
            langButtons[i].setTextColor(on ? 0xFFFF8B3D : 0xFFFFFFFF);
        }
    }

    private class LoadTask extends AsyncTask<Void, Void, List<QnapClient.NasItem>> {
        private final String target;
        private String error;

        LoadTask(String target) {
            this.target = target;
        }

        @Override
        protected List<QnapClient.NasItem> doInBackground(Void... voids) {
            try {
                return client.list(target);
            } catch (Exception e) {
                error = e.getMessage();
                return null;
            }
        }

        @Override
        protected void onPostExecute(List<QnapClient.NasItem> result) {
            if (!target.equals(path)) {
                return;
            }
            loading.setVisibility(View.GONE);
            if (result == null) {
                errorBox.setVisibility(View.VISIBLE);
                grid.setVisibility(View.GONE);
                if ("login".equals(error)) {
                    lastError = "login";
                    errorText.setText(getString(R.string.error_login));
                } else if ("2fa".equals(error)) {
                    lastError = "2fa";
                    errorText.setText(getString(R.string.error_2fa));
                } else {
                    lastError = "network";
                    errorText.setText(getString(R.string.error_network));
                }
                return;
            }
            items.clear();
            items.addAll(result);
            adapter.notifyDataSetChanged();
            grid.setVisibility(View.VISIBLE);
            empty.setVisibility(result.isEmpty() ? View.VISIBLE : View.GONE);
            lastError = null;
        }
    }

    private class TileAdapter extends BaseAdapter {
        public int getCount() {
            return items.size();
        }
        public Object getItem(int position) {
            return items.get(position);
        }
        public long getItemId(int position) {
            return position;
        }
        public View getView(int position, View convertView, ViewGroup parent) {
            TileHolder holder;
            if (convertView == null) {
                convertView = getLayoutInflater().inflate(R.layout.item_tile, parent, false);
                holder = new TileHolder();
                holder.card = convertView.findViewById(R.id.tile_card);
                holder.thumb = (ImageView) convertView.findViewById(R.id.tile_thumb);
                holder.glyph = (TextView) convertView.findViewById(R.id.tile_glyph);
                holder.badge = (TextView) convertView.findViewById(R.id.tile_badge);
                holder.name = (TextView) convertView.findViewById(R.id.tile_name);
                holder.kind = (TextView) convertView.findViewById(R.id.tile_kind);
                convertView.setTag(holder);
            } else {
                holder = (TileHolder) convertView.getTag();
            }
            QnapClient.NasItem item = items.get(position);
            holder.card.setBackgroundDrawable(roundBg(colorFor(item.name, item.folder ? FOLDER_COLORS : VIDEO_COLORS), dp(24)));
            holder.name.setText(item.folder ? item.name : QnapClient.displayName(item.name));
            holder.kind.setText(item.folder ? getString(R.string.folder) : getString(R.string.cartoon));
            if (item.folder) {
                holder.glyph.setText("▣");
                thumbs.bindFolder(item.path, holder.thumb, holder.glyph, holder.badge);
            } else {
                holder.glyph.setText("▶");
                thumbs.bind(item.path, holder.thumb, holder.glyph, holder.badge);
            }
            return convertView;
        }
    }

    private static class TileHolder {
        View card;
        ImageView thumb;
        TextView glyph;
        TextView badge;
        TextView name;
        TextView kind;
    }
}

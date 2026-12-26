package io.github.k8home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 1.0.179 (이슈 #30 버그 2): Gen5W 순정에는 갤러리/문서 선택기 앱이 없어 ACTION_GET_CONTENT 가 실패하는 경우가 많다.
 * 외부 선택기 앱이 없을 때 자체 내장 이미지 선택기(기본 초기화 + 순정/내장 아바타 + /sdcard · USB PNG/JPG 직접 스캔)를 제공한다.
 */
final class BuiltInPhotoPicker {
    interface Callback {
        /** 선택 완료. dataUrl == "" 이면 기본 사진으로 초기화, null 이면 실패. */
        void onPicked(String dataUrl);
    }

    private static final int MAX_FILES = 80;
    private static final int MAX_DEPTH = 3;
    private static final String[] SCAN_ROOTS = {
        "/sdcard/Pictures", "/sdcard/DCIM", "/sdcard/Download", "/sdcard",
        "/storage/sdcard0/Pictures", "/storage/sdcard0/Download", "/storage/sdcard0",
        "/storage/usb", "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/usb", "/mnt/usb0", "/mnt/usb1", "/mnt/media_rw"
    };
    private static final int[] PRESET_COLORS = {
        0xFF2B6CB0, 0xFF2C7A7B, 0xFF805AD5, 0xFFC05621, 0xFFB83280, 0xFF38A169
    };
    private static final String[] PRESET_LABELS = {
        "블루", "민트", "퍼플", "오렌지", "로즈", "그린"
    };

    private static final class Entry {
        static final int KIND_CLEAR = 0;
        static final int KIND_STOCK_AVATAR = 1;
        static final int KIND_PRESET = 2;
        static final int KIND_FILE = 3;
        final int kind;
        final String label;
        final String sourceTag;
        final int index;
        final File file;
        Bitmap thumb;
        byte[] stockBytes;

        Entry(int kind, String label, String sourceTag, int index, File file) {
            this.kind = kind;
            this.label = label;
            this.sourceTag = sourceTag;
            this.index = index;
            this.file = file;
        }
    }

    private BuiltInPhotoPicker() {}

    static boolean isSupportedImageName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp");
    }

    static void show(final Activity activity, final String target, final Callback callback) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || callback == null) return;
        final boolean isProfile = "profile0".equals(target) || "profile1".equals(target);
        final Handler main = new Handler(Looper.getMainLooper());
        final List<Entry> entries = new ArrayList<Entry>();
        entries.add(new Entry(Entry.KIND_CLEAR, "기본(지우기)", "기본", 0, null));
        if (isProfile) {
            for (int i = 0; i < PRESET_COLORS.length; i++) {
                entries.add(new Entry(Entry.KIND_PRESET, "아바타 " + PRESET_LABELS[i], "내장", i, null));
            }
        }

        final LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14171C);
        root.setPadding(24, 18, 24, 16);

        final TextView status = new TextView(activity);
        status.setTextColor(0xFFA9B4C2);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setText("내장 저장소 및 USB 사진 검색 중...");
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final GridView grid = new GridView(activity);
        grid.setNumColumns(4);
        grid.setHorizontalSpacing(14);
        grid.setVerticalSpacing(14);
        grid.setPadding(0, 14, 0, 8);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 420);
        root.addView(grid, gridLp);

        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int position) { return entries.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout cell;
                ImageView iv;
                TextView tv;
                if (convertView instanceof LinearLayout && convertView.getTag() instanceof View[]) {
                    cell = (LinearLayout) convertView;
                    View[] refs = (View[]) convertView.getTag();
                    iv = (ImageView) refs[0];
                    tv = (TextView) refs[1];
                } else {
                    cell = new LinearLayout(activity);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(8, 8, 8, 8);
                    GradientDrawable cbg = new GradientDrawable();
                    cbg.setColor(0xFF1F242C);
                    cbg.setCornerRadius(12f);
                    cbg.setStroke(1, 0x33FFFFFF);
                    cell.setBackground(cbg);
                    iv = new ImageView(activity);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    cell.addView(iv, new LinearLayout.LayoutParams(128, 96));
                    tv = new TextView(activity);
                    tv.setTextColor(0xFFEAEFF5);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setGravity(Gravity.CENTER_HORIZONTAL);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tlp.topMargin = 6;
                    cell.addView(tv, tlp);
                    cell.setTag(new View[] {iv, tv});
                }
                Entry e = entries.get(position);
                tv.setText("[" + e.sourceTag + "] " + e.label);
                if (e.thumb != null) {
                    iv.setImageBitmap(e.thumb);
                } else if (e.kind == Entry.KIND_CLEAR) {
                    e.thumb = makeClearThumb();
                    iv.setImageBitmap(e.thumb);
                } else if (e.kind == Entry.KIND_PRESET) {
                    e.thumb = makePresetAvatar(e.index, 160);
                    iv.setImageBitmap(e.thumb);
                } else {
                    iv.setImageDrawable(null);
                }
                return cell;
            }
        };
        grid.setAdapter(adapter);

        String title = isProfile ? "프로필 사진 선택" : ("split".equals(target) ? "분할 화면 사진 선택" : "대기 화면 사진 선택");
        final AlertDialog dialog = new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(title)
            .setView(root)
            .setNegativeButton("닫기", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { d.dismiss(); }
            })
            .create();

        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= entries.size()) return;
                final Entry chosen = entries.get(position);
                dialog.dismiss();
                if (chosen.kind == Entry.KIND_CLEAR) {
                    callback.onPicked("");
                    return;
                }
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String dataUrl = encodeEntry(chosen);
                        main.post(new Runnable() {
                            @Override public void run() {
                                if (!activity.isFinishing() && !activity.isDestroyed()) callback.onPicked(dataUrl);
                            }
                        });
                    }
                }, "k8-photo-pick").start();
            }
        });

        dialog.show();

        // 백그라운드에서 순정 아바타 + 로컬/USB 이미지 스캔 및 썸네일 디코딩
        final Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final List<Entry> found = new ArrayList<Entry>();
                if (isProfile) loadStockAvatars(app, found);
                List<File> files = scanImageFiles();
                for (File f : files) {
                    String path = f.getAbsolutePath().toLowerCase(Locale.ROOT);
                    String tag = (path.contains("usb") || path.contains("media_rw")) ? "USB" : "내장";
                    Entry e = new Entry(Entry.KIND_FILE, f.getName(), tag, 0, f);
                    e.thumb = decodeSampledFile(f, 160);
                    if (e.thumb != null) found.add(e);
                }
                main.post(new Runnable() {
                    @Override public void run() {
                        if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                        entries.addAll(found);
                        adapter.notifyDataSetChanged();
                        int fileCount = 0;
                        for (Entry e : found) if (e.kind == Entry.KIND_FILE) fileCount++;
                        status.setText(fileCount > 0
                            ? ("총 " + entries.size() + "개 (내장/USB 사진 " + fileCount + "장 발견)")
                            : (isProfile
                                ? "USB·내장 저장소에 JPG/PNG 파일이 없어 기본 아바타를 표시합니다."
                                : "USB 또는 /sdcard/Pictures 폴더에 JPG/PNG 사진을 넣어 주세요."));
                    }
                });
            }
        }, "k8-photo-scan").start();
    }

    private static void loadStockAvatars(Context app, List<Entry> out) {
        try {
            String pkg = "com.hkmc.system.app.userprofile";
            Resources res = app.getPackageManager().getResourcesForApplication(pkg);
            for (int i = 1; i <= 11; i++) {
                String name = String.format(Locale.US, "pro_ic_detailinfo_03_%02d", i);
                int id = res.getIdentifier(name, "drawable", pkg);
                if (id == 0) continue;
                java.io.InputStream in = res.openRawResource(id);
                try {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                    byte[] raw = buf.toByteArray();
                    Bitmap thumb = decodeSampledBytes(raw, 160);
                    if (thumb != null) {
                        Entry e = new Entry(Entry.KIND_STOCK_AVATAR, "순정 " + i, "순정", i, null);
                        e.stockBytes = raw;
                        e.thumb = thumb;
                        out.add(e);
                    }
                } finally {
                    try { in.close(); } catch (IOException ignored) { }
                }
            }
        } catch (Exception | LinkageError ignored) { }
    }

    static List<File> scanImageFiles() {
        List<File> out = new ArrayList<File>();
        Set<String> visitedDirs = new LinkedHashSet<String>();
        Set<String> visitedFiles = new LinkedHashSet<String>();
        for (String rootPath : SCAN_ROOTS) {
            if (out.size() >= MAX_FILES) break;
            File root = new File(rootPath);
            if (!root.isDirectory() || !root.canRead()) continue;
            scanDir(root, 0, visitedDirs, visitedFiles, out);
        }
        return out;
    }

    private static void scanDir(File dir, int depth, Set<String> visitedDirs, Set<String> visitedFiles, List<File> out) {
        if (depth > MAX_DEPTH || out.size() >= MAX_FILES) return;
        String canon;
        try { canon = dir.getCanonicalPath(); } catch (IOException e) { canon = dir.getAbsolutePath(); }
        if (!visitedDirs.add(canon)) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, new Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        for (File child : children) {
            if (out.size() >= MAX_FILES) break;
            String name = child.getName();
            if (name.startsWith(".") || "Android".equalsIgnoreCase(name) || "LOST.DIR".equalsIgnoreCase(name)) continue;
            if (child.isDirectory()) {
                scanDir(child, depth + 1, visitedDirs, visitedFiles, out);
            } else if (child.isFile() && child.length() > 100 && child.length() < 15 * 1024 * 1024 && isSupportedImageName(name)) {
                String fc;
                try { fc = child.getCanonicalPath(); } catch (IOException e) { fc = child.getAbsolutePath(); }
                if (visitedFiles.add(fc)) out.add(child);
            }
        }
    }

    private static String encodeEntry(Entry e) {
        Bitmap bmp = null;
        try {
            if (e.kind == Entry.KIND_PRESET) {
                bmp = makePresetAvatar(e.index, 320);
            } else if (e.kind == Entry.KIND_STOCK_AVATAR && e.stockBytes != null) {
                bmp = decodeSampledBytes(e.stockBytes, 512);
            } else if (e.kind == Entry.KIND_FILE && e.file != null) {
                bmp = decodeSampledFile(e.file, 1024);
            }
            if (bmp == null) return null;
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            boolean ok = bmp.compress(Bitmap.CompressFormat.JPEG, 76, jpeg);
            if (!ok || jpeg.size() > 450000) {
                jpeg.reset();
                ok = bmp.compress(Bitmap.CompressFormat.JPEG, 58, jpeg);
            }
            if (!ok || jpeg.size() > 450000) return null;
            return "data:image/jpeg;base64," + Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    private static Bitmap decodeSampledFile(File f, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > maxDim) o.inSampleSize *= 2;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    private static Bitmap decodeSampledBytes(byte[] raw, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > maxDim) o.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
        } catch (RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    private static Bitmap makeClearThumb() {
        Bitmap b = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF232933);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF9BA8B8);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4f);
        c.drawCircle(64f, 34f, 14f, p);
        c.drawArc(new android.graphics.RectF(36f, 52f, 92f, 92f), 180f, 180f, false, p);
        return b;
    }

    private static Bitmap makePresetAvatar(int idx, int size) {
        int col = PRESET_COLORS[Math.abs(idx) % PRESET_COLORS.length];
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(col);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setAlpha(235);
        c.drawCircle(size * 0.5f, size * 0.38f, size * 0.17f, p);
        c.drawArc(new android.graphics.RectF(size * 0.22f, size * 0.58f, size * 0.78f, size * 1.06f), 180f, 180f, true, p);
        return b;
    }
}

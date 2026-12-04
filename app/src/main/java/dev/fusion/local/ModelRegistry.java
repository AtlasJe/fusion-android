package dev.fusion.local;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** App-private metadata for user-downloaded GGUF and LiteRT-LM model files. */
public final class ModelRegistry {
    private static final String PREFS = "fusion_local_models";
    private static final String KEY_MODELS = "models_v1";

    public static final class ModelItem {
        public String id;
        public String role;
        public String format;
        public String name;
        public String fileName;
        public String filePath;
        public long downloadId;
        public long addedAt;
        public long expectedBytes;
        public String expectedSha256;

        ModelItem() { }
    }

    private ModelRegistry() { }

    /** Vision uses LiteRT-LM bundles; Text and Code keep using GGUF. */
    public static String formatForRole(String role) {
        return "vision".equals(role) ? "litertlm" : "gguf";
    }

    public static File modelsDirectory(Context context) {
        File base = context.getExternalFilesDir("models");
        if (base == null) base = new File(context.getFilesDir(), "models");
        if (!base.exists()) base.mkdirs();
        return base;
    }

    public static synchronized List<ModelItem> getAll(Context context) {
        List<ModelItem> result = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_MODELS, "[]");
            if (raw == null || raw.trim().isEmpty()) return result;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null) continue;
                ModelItem item = new ModelItem();
                item.id = json.optString("id", "");
                item.role = json.optString("role", "text");
                item.format = json.optString("format", "gguf");
                item.name = json.optString("name", "Local model");
                item.fileName = json.optString("fileName", "");
                item.filePath = json.optString("filePath", "");
                item.downloadId = json.optLong("downloadId", -1L);
                item.addedAt = json.optLong("addedAt", 0L);
                item.expectedBytes = json.optLong("expectedBytes", 0L);
                item.expectedSha256 = json.optString("expectedSha256", "");
                result.add(item);
            }
        } catch (Exception ignored) { }
        return result;
    }

    public static synchronized void add(Context context, ModelItem item) {
        List<ModelItem> items = getAll(context);
        items.add(item);
        save(context, items);
    }

    public static synchronized void remove(Context context, String id, boolean deleteFile) {
        List<ModelItem> items = getAll(context);
        ModelItem target = null;
        for (ModelItem item : items) {
            if (item.id.equals(id)) {
                target = item;
                break;
            }
        }
        if (target != null && deleteFile && target.filePath != null) {
            try {
                File root = modelsDirectory(context).getCanonicalFile();
                File candidate = new File(target.filePath).getCanonicalFile();
                if (candidate.getPath().startsWith(root.getPath() + File.separator)) candidate.delete();
            } catch (Exception ignored) { }
        }
        List<ModelItem> retained = new ArrayList<>();
        for (ModelItem item : items) if (!item.id.equals(id)) retained.add(item);
        save(context, retained);
    }

    private static void save(Context context, List<ModelItem> items) {
        JSONArray array = new JSONArray();
        for (ModelItem item : items) {
            JSONObject json = new JSONObject();
            try {
                json.put("id", item.id);
                json.put("role", item.role);
                json.put("format", item.format == null ? "gguf" : item.format);
                json.put("name", item.name);
                json.put("fileName", item.fileName);
                json.put("filePath", item.filePath);
                json.put("downloadId", item.downloadId);
                json.put("addedAt", item.addedAt);
                json.put("expectedBytes", item.expectedBytes);
                json.put("expectedSha256", item.expectedSha256 == null ? "" : item.expectedSha256);
            } catch (Exception ignored) { }
            array.put(json);
        }
        prefs(context).edit().putString(KEY_MODELS, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}

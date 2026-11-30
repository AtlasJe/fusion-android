package dev.fusion.local;

import android.content.Context;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic, offline demonstration analyzers. These are not AI models. */
public final class PrototypeAnalyzer {
    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "with", "this", "that", "from", "your", "you", "are",
            "was", "were", "have", "has", "not", "but", "can", "will", "its", "into",
            "our", "their", "then", "than", "what", "when", "where", "which", "who",
            "how", "why", "all", "any", "one", "two", "about", "after", "also", "been",
            "being", "because", "before", "between", "both", "could", "did", "does", "doing",
            "down", "during", "each", "few", "get", "got", "here", "him", "his", "just",
            "more", "most", "other", "out", "over", "same", "she", "should", "some", "such",
            "them", "there", "these", "they", "through", "too", "under", "until", "very",
            "we", "while", "would"
    ));

    private PrototypeAnalyzer() { }

    public static String analyze(Context context, String role, String task,
                                 String previousResult, Uri imageUri) throws Exception {
        switch (role) {
            case "vision":
                return inspectImage(context, imageUri);
            case "code":
                return inspectCode(task, previousResult);
            case "text":
            default:
                return inspectText(task, previousResult);
        }
    }

    private static String inspectImage(Context context, Uri uri) {
        StringBuilder out = new StringBuilder();
        out.append("Image specialist demo\n");
        if (uri == null) {
            out.append("No image attached. Attach one to inspect its technical details.\n");
        } else {
            String name = "selected image";
            String mime = "file type unavailable";
            String size = "size unavailable";
            try (Cursor cursor = context.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (nameCol >= 0 && !cursor.isNull(nameCol)) name = cursor.getString(nameCol);
                    if (sizeCol >= 0 && !cursor.isNull(sizeCol)) size = humanBytes(cursor.getLong(sizeCol));
                }
            } catch (Exception ignored) { }
            try {
                String found = context.getContentResolver().getType(uri);
                if (found != null) mime = found;
            } catch (Exception ignored) { }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
                if (stream != null) BitmapFactory.decodeStream(stream, null, bounds);
            } catch (Exception ignored) { }

            out.append("File: ").append(name).append('\n');
            out.append("Format: ").append(mime).append('\n');
            out.append("Size: ").append(size).append('\n');
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                out.append("Dimensions: ").append(bounds.outWidth).append(" × ")
                        .append(bounds.outHeight).append(" px\n");
            } else {
                out.append("Dimensions: could not be read\n");
            }
            out.append("Visual understanding: unavailable; this version does not include a vision model.\n");
        }
        out.append("This result only demonstrates the agent's turn; it is not an AI-generated description.");
        return out.toString();
    }

    private static String inspectCode(String task, String previousResult) {
        String source = task == null ? "" : task;
        if (source.trim().isEmpty() && previousResult != null) source = previousResult;
        String[] lines = source.split("\\R", -1);
        int nonEmpty = 0;
        int todo = 0;
        int fixme = 0;
        int openBraces = 0;
        int closeBraces = 0;
        int openParens = 0;
        int closeParens = 0;
        for (String line : lines) {
            if (!line.trim().isEmpty()) nonEmpty++;
            todo += occurrences(line, "TODO");
            fixme += occurrences(line, "FIXME");
            openBraces += occurrences(line, "{");
            closeBraces += occurrences(line, "}");
            openParens += occurrences(line, "(");
            closeParens += occurrences(line, ")");
        }
        String language = detectLanguage(source);
        StringBuilder out = new StringBuilder("Code specialist demo\n");
        if (source.trim().isEmpty()) {
            out.append("No code was provided for review.\n");
        } else {
            out.append("Lines: ").append(lines.length).append(" (non-empty: ").append(nonEmpty).append(")\n");
            out.append("Characters: ").append(source.length()).append("\n");
            out.append("Likely language: ").append(language).append(" (heuristic)\n");
            if (todo > 0 || fixme > 0) {
                out.append("Markers found: TODO ").append(todo)
                        .append(", FIXME ").append(fixme).append("\n");
            } else {
                out.append("TODO/FIXME markers: none found\n");
            }
            if (openBraces != closeBraces || openParens != closeParens) {
                out.append("Heuristic warning: open/closed braces ")
                        .append(openBraces).append('/').append(closeBraces)
                        .append("; parentheses ").append(openParens).append('/').append(closeParens).append("\n");
            } else {
                out.append("Basic brace and parenthesis balance: matches (not a substitute for a compiler)\n");
            }
        }
        out.append("The code was not executed or compiled; no AI semantic review was performed.");
        return out.toString();
    }

    private static String inspectText(String task, String previousResult) {
        String text = task == null ? "" : task;
        if (text.trim().isEmpty() && previousResult != null) text = previousResult;
        String trimmed = text.trim();
        String[] words = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        Map<String, Integer> counts = new HashMap<>();
        Matcher matcher = Pattern.compile("[\\p{L}\\p{N}]{3,}").matcher(trimmed.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String word = matcher.group();
            if (!STOP_WORDS.contains(word)) counts.put(word, counts.getOrDefault(word, 0) + 1);
        }
        List<Map.Entry<String, Integer>> top = new ArrayList<>(counts.entrySet());
        top.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                .thenComparing(Map.Entry::getKey));

        StringBuilder out = new StringBuilder("Prueba del especialista de texto\n");
        if (words.length == 0) {
            out.append("No text to measure. Enter a prompt or snippet.\n");
        } else {
            int readingMinutes = Math.max(1, (int) Math.ceil(words.length / 200.0));
            out.append("Words: ").append(words.length).append("\n");
            out.append("Characters: ").append(trimmed.length()).append("\n");
            out.append("Estimated reading time: ").append(readingMinutes).append(" min\n");
            out.append("Repeated terms: ");
            if (top.isEmpty()) {
                out.append("no notable repetitions\n");
            } else {
                int limit = Math.min(5, top.size());
                for (int i = 0; i < limit; i++) {
                    if (i > 0) out.append(", ");
                    out.append(top.get(i).getKey()).append(" (×").append(top.get(i).getValue()).append(')');
                }
                out.append('\n');
            }
        }
        out.append("No summary or answer was generated; this is a local demo statistic.");
        return out.toString();
    }

    private static String detectLanguage(String source) {
        String s = source.toLowerCase(Locale.ROOT);
        if (s.contains("function ") || s.contains("const ") || s.contains("=>")) return "JavaScript/TypeScript";
        if (s.contains("def ") || s.contains("import ") && s.contains(":\n")) return "Python";
        if (s.contains("public class ") || s.contains("system.out.println")) return "Java";
        if (s.contains("fn main") || s.contains("let mut ")) return "Rust";
        if (s.contains("#include") || s.contains("std::")) return "C/C++";
        if (s.contains("<html") || s.contains("</div>")) return "HTML";
        return "unidentified";
    }

    private static int occurrences(String text, String needle) {
        int total = 0;
        int pos = 0;
        while ((pos = text.indexOf(needle, pos)) >= 0) {
            total++;
            pos += needle.length();
        }
        return total;
    }

    private static String humanBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }
}

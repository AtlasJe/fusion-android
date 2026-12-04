package dev.fusion.local;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.navigationrail.NavigationRailView;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Fusion's Android UI; local inference is provided by the full build variant. */
public class MainActivity extends AppCompatActivity {
    private static final int PAGE_HOME = 10;
    private static final int PAGE_AGENTS = 20;
    private static final int PAGE_HISTORY = 30;
    private static final String DEFAULT_VISION_MODEL_URL = "https://huggingface.co/litert-community/SmolVLM2-500M/resolve/307bf6d1018edd2c2d0903b92628151bdb5cc2b7/SmolVLM2-500M.litertlm?download=true";
    private static final long DEFAULT_VISION_MODEL_BYTES = 363085824L;
    private static final String DEFAULT_VISION_MODEL_SHA256 = "7b432bbc0a5c54ba15ecb2f039a7711c1cfb1fe38badec01397a076b5043f74e";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<AgentOrchestrator.StepResult> currentResults = new ArrayList<>();
    private final List<SessionEntry> sessionHistory = new ArrayList<>();
    private final List<ChatMessage> chatMessages = new ArrayList<>();
    private final Map<String, TextView> modelStatusViews = new HashMap<>();
    private final Map<String, ModelRegistry.ModelItem> visibleModels = new HashMap<>();

    private AgentOrchestrator orchestrator;
    private ActivityResultLauncher<String> imagePicker;
    private BroadcastReceiver downloadReceiver;
    private LinearLayout appRoot;
    private LinearLayout workArea;
    private FrameLayout pageFrame;
    private MaterialToolbar toolbar;
    private NavigationRailView navigationRail;
    private BottomNavigationView bottomNavigation;
    private NestedScrollView homeScroll;
    private TextInputEditText taskEditor;
    private TextView attachedImageLabel;
    private TextView flowStatus;
    private LinearLayout resultContainer;
    private MaterialButton runButton;
    private String taskDraft = "";
    private String routeMode = "auto";
    private String modelSearchQuery = "";
    private Uri selectedImage;
    private String selectedImageName = "";
    private int currentPage = PAGE_HOME;
    private boolean expandedLayout;
    private boolean busy;
    private final Runnable pollModels = new Runnable() {
        @Override public void run() {
            if (currentPage == PAGE_AGENTS && !isFinishing()) {
                updateModelStatusLabels();
                handler.postDelayed(this, 1400L);
            }
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivitiesIfAvailable(getApplication());
        super.onCreate(savedInstanceState);
        orchestrator = new AgentOrchestrator(this);
        expandedLayout = getResources().getConfiguration().smallestScreenWidthDp >= 600;
        imagePicker = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri == null) return;
            selectedImage = uri;
            selectedImageName = queryDisplayName(uri);
            if (attachedImageLabel != null) attachedImageLabel.setText(selectedImageName);
            if (currentPage == PAGE_HOME) renderPage();
        });

        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        buildShell();
        registerDownloadReceiver();
        renderPage();
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_actions, menu);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_chat_options) {
            showChatOptionsDialog();
            return true;
        }
        if (id == R.id.action_privacy) {
            showPrivacyDialog();
            return true;
        }
        if (id == R.id.action_settings) {
            showSettingsDialog();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void buildShell() {
        appRoot = new LinearLayout(this);
        // The UI is generated dynamically and session data is in memory; stale child-view state is unsafe to restore.
        appRoot.setSaveFromParentEnabled(false);
        appRoot.setOrientation(LinearLayout.VERTICAL);
        appRoot.setBackgroundColor(color(com.google.android.material.R.attr.colorSurface, Color.WHITE));
        appRoot.setClipToPadding(false);
        ViewCompat.setOnApplyWindowInsetsListener(appRoot, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return windowInsets;
        });

        toolbar = new MaterialToolbar(this);
        toolbar.setLogo(R.drawable.ic_fusion);
        toolbar.setLogoDescription("Fusion");
        toolbar.setTitle("Fusion");
        toolbar.setSubtitle("Local AI · text and code");
        toolbar.setTitleTextColor(color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
        toolbar.setSubtitleTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY));
        toolbar.setElevation(0f);
        toolbar.setContentInsetStartWithNavigation(dp(16));
        appRoot.addView(toolbar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(72)));
        setSupportActionBar(toolbar);

        workArea = new LinearLayout(this);
        workArea.setOrientation(LinearLayout.HORIZONTAL);
        workArea.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        appRoot.addView(workArea);

        pageFrame = new FrameLayout(this);
        pageFrame.setBackgroundColor(color(com.google.android.material.R.attr.colorSurface, Color.WHITE));
        if (expandedLayout) {
            navigationRail = new NavigationRailView(this);
            navigationRail.setLabelVisibilityMode(NavigationRailView.LABEL_VISIBILITY_LABELED);
            navigationRail.setBackgroundColor(color(com.google.android.material.R.attr.colorSurface, Color.WHITE));
            navigationRail.getMenu().add(0, PAGE_HOME, 0, "Home").setIcon(R.drawable.ic_home);
            navigationRail.getMenu().add(0, PAGE_AGENTS, 1, "Agents").setIcon(R.drawable.ic_agents);
            navigationRail.getMenu().add(0, PAGE_HISTORY, 2, "Activity").setIcon(R.drawable.ic_history);
            navigationRail.setOnItemSelectedListener(item -> selectPage(item.getItemId()));
            workArea.addView(navigationRail, new LinearLayout.LayoutParams(dp(92),
                    ViewGroup.LayoutParams.MATCH_PARENT));
            workArea.addView(pageFrame, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            workArea.addView(pageFrame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            bottomNavigation = new BottomNavigationView(this);
            bottomNavigation.getMenu().add(0, PAGE_HOME, 0, "Home").setIcon(R.drawable.ic_home);
            bottomNavigation.getMenu().add(0, PAGE_AGENTS, 1, "Agents").setIcon(R.drawable.ic_agents);
            bottomNavigation.getMenu().add(0, PAGE_HISTORY, 2, "Activity").setIcon(R.drawable.ic_history);
            bottomNavigation.setOnItemSelectedListener(item -> selectPage(item.getItemId()));
            appRoot.addView(bottomNavigation, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        setContentView(appRoot);
        ViewCompat.requestApplyInsets(appRoot);
    }

    private boolean selectPage(int page) {
        if (page != PAGE_HOME && page != PAGE_AGENTS && page != PAGE_HISTORY) return false;
        currentPage = page;
        handler.removeCallbacks(pollModels);
        renderPage();
        if (page == PAGE_AGENTS) handler.postDelayed(pollModels, 300L);
        return true;
    }

    private void renderPage() {
        modelStatusViews.clear();
        visibleModels.clear();
        pageFrame.removeAllViews();
        homeScroll = null;
        taskEditor = null;
        attachedImageLabel = null;
        flowStatus = null;
        resultContainer = null;
        runButton = null;

        NestedScrollView scroll = new NestedScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int side = expandedLayout ? 30 : 20;
        page.setPadding(dp(side), dp(22), dp(side), dp(34));
        scroll.addView(page, new NestedScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageFrame.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (currentPage == PAGE_HOME) {
            homeScroll = scroll;
            buildHome(page);
        } else if (currentPage == PAGE_AGENTS) {
            buildAgents(page);
        } else {
            buildHistory(page);
        }

        // setSelectedItemId dispatches the selection listener and can recursively render the page.
        if (navigationRail != null) {
            MenuItem selected = navigationRail.getMenu().findItem(currentPage);
            if (selected != null && !selected.isChecked()) selected.setChecked(true);
        }
        if (bottomNavigation != null) {
            MenuItem selected = bottomNavigation.getMenu().findItem(currentPage);
            if (selected != null && !selected.isChecked()) selected.setChecked(true);
        }
    }

    private void buildHome(LinearLayout page) {
        addText(page, "Chat with Fusion", 30, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 4);
        addText(page, "Private, on-device tasks with local Text, Code, and Vision specialists.",
                16, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 16);

        resultContainer = column();
        if (chatMessages.isEmpty()) {
            MaterialCardView emptyCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                    color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
            LinearLayout emptyBody = column();
            emptyBody.setPadding(dp(18), dp(18), dp(18), dp(18));
            addText(emptyBody, "Start with a task", 20, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 6);
            addText(emptyBody, "Fusion keeps chat in memory for this session; it does not save your prompts or replies.",
                    14, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 10);
            addText(emptyBody, "Text and Code use .gguf · Vision uses a separate .litertlm bundle",
                    13, true, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 12);
            addText(emptyBody, "Try a starter", 15, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 7);
            HorizontalScrollView startersScroll = new HorizontalScrollView(this);
            startersScroll.setHorizontalScrollBarEnabled(false);
            ChipGroup starters = new ChipGroup(this);
            starters.setChipSpacingHorizontal(dp(8));
            String[] starterPrompts = {"Explain a concept", "Review code", "Ask about an image"};
            for (String prompt : starterPrompts) {
                Chip chip = new Chip(this);
                chip.setText(prompt);
                chip.setCheckable(false);
                chip.setOnClickListener(v -> {
                    if (taskEditor == null) return;
                    String value;
                    if ("Explain a concept".equals(prompt)) {
                        value = "Explain this concept in simple terms: ";
                    } else if ("Review code".equals(prompt)) {
                        value = "Review this code for bugs and suggest improvements:\n";
                    } else {
                        value = "Describe this image.";
                        showSnackbar("Attach an image to use Vision.");
                    }
                    taskEditor.setText(value);
                    taskEditor.setSelection(taskEditor.length());
                    taskEditor.requestFocus();
                });
                starters.addView(chip, new ChipGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            }
            startersScroll.addView(starters, new HorizontalScrollView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            emptyBody.addView(startersScroll, matchWrap());
            emptyCard.addView(emptyBody);
            resultContainer.addView(emptyCard, matchWrap());
        } else {
            addText(page, "Conversation", 19, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 8);
            for (ChatMessage message : chatMessages) addChatBubble(resultContainer, message);
        }
        page.addView(resultContainer, matchWrap());
        addSpace(page, 18);

        MaterialCardView taskCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
        LinearLayout taskBody = column();
        taskBody.setPadding(dp(18), dp(18), dp(18), dp(18));
        addText(taskBody, "Message", 20, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 12);

        TextInputLayout inputLayout = new TextInputLayout(this);
        inputLayout.setHint("Enter a prompt, text, or code");
        inputLayout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        inputLayout.setHintEnabled(true);
        TextInputEditText editor = new TextInputEditText(inputLayout.getContext());
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setMinLines(4);
        editor.setMaxLines(8);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setTextSize(16);
        editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
        editor.setText(taskDraft);
        inputLayout.addView(editor, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        taskBody.addView(inputLayout, matchWrap());
        taskEditor = editor;
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                taskDraft = s == null ? "" : s.toString();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        addSpace(taskBody, 17);
        addText(taskBody, "Workflow", 15, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 7);
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        ChipGroup chipGroup = new ChipGroup(this);
        chipGroup.setSingleSelection(true);
        chipGroup.setSelectionRequired(true);
        chipGroup.setChipSpacingHorizontal(dp(8));
        String[][] choices = {
                {"auto", "Automatic"}, {"text", "Text"}, {"code", "Code"},
                {"vision", "Vision"}, {"sequence", "Sequence"}
        };
        for (String[] choice : choices) {
            Chip chip = new Chip(this);
            chip.setText(choice[1]);
            chip.setCheckable(true);
            chip.setClickable(true);
            chip.setEnabled(true);
            chip.setTag(choice[0]);
            chip.setTextSize(14);
            chip.setOnCheckedChangeListener((button, checked) -> {
                if (checked) routeMode = String.valueOf(button.getTag());
            });
            chipGroup.addView(chip, new ChipGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            if (routeMode.equals(choice[0])) chip.setChecked(true);
        }
        chipScroll.addView(chipGroup, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        taskBody.addView(chipScroll, matchWrap());
        addText(taskBody, "Sequence mode passes each result along before starting the next specialist.",
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);

        addSpace(taskBody, 14);
        LinearLayout fileRow = new LinearLayout(this);
        fileRow.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton attachButton = new MaterialButton(this);
        attachButton.setText("Attach image");
        attachButton.setIconResource(R.drawable.ic_image);
        attachButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        attachButton.setOnClickListener(v -> imagePicker.launch("image/*"));
        fileRow.addView(attachButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        attachedImageLabel = addText(fileRow,
                selectedImageName.isEmpty() ? "Optional" : selectedImageName,
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 12, 0);
        MaterialButton removeImageButton = new MaterialButton(this);
        removeImageButton.setText("Remove");
        removeImageButton.setEnabled(selectedImage != null);
        removeImageButton.setOnClickListener(v -> {
            selectedImage = null;
            selectedImageName = "";
            renderPage();
        });
        fileRow.addView(removeImageButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        taskBody.addView(fileRow, matchWrap());
        addText(taskBody, "Vision accepts JPEG, PNG, or WebP images up to 50 MiB. Choose Automatic, Vision, or Sequence to inspect an image.",
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);

        addSpace(taskBody, 17);
        runButton = new MaterialButton(this);
        runButton.setText(busy ? "Generating locally…" : "Send message");
        runButton.setIconResource(R.drawable.ic_agents);
        runButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        runButton.setCornerRadius(dp(16));
        runButton.setEnabled(!busy);
        runButton.setOnClickListener(v -> startFlow());
        taskBody.addView(runButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        taskCard.addView(taskBody);
        page.addView(taskCard, matchWrap());
        addSpace(page, 11);
        flowStatus = addText(page,
                busy ? "The coordinator is waiting for the active specialist…"
                        : "Ready · local generation starts when you send a task.",
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 2, 0);
        if (busy) updateCurrentPageStatus("The active specialist is working; the others are waiting.");
    }

    private View buildFlowStrip() {
        MaterialCardView flowCard = card(color(com.google.android.material.R.attr.colorPrimaryContainer, 0xFFE2E4FF));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(flowNode("1", "Coordinator"), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(flowConnector(), new LinearLayout.LayoutParams(dp(26), dp(2)));
        row.addView(flowNode("2", "One specialist"), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(flowConnector(), new LinearLayout.LayoutParams(dp(26), dp(2)));
        row.addView(flowNode("3", "Return"), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        flowCard.addView(row);
        return flowCard;
    }

    private View flowNode(String number, String title) {
        LinearLayout node = new LinearLayout(this);
        node.setOrientation(LinearLayout.VERTICAL);
        node.setGravity(Gravity.CENTER);
        TextView step = new TextView(this);
        step.setText(number);
        step.setGravity(Gravity.CENTER);
        step.setTextSize(13);
        step.setTypeface(null, android.graphics.Typeface.BOLD);
        step.setTextColor(color(com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF242747));
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(color(com.google.android.material.R.attr.colorSurface, Color.WHITE));
        step.setBackground(circle);
        node.addView(step, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView caption = new TextView(this);
        caption.setText(title);
        caption.setTextSize(12);
        caption.setGravity(Gravity.CENTER);
        caption.setTextColor(color(com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF242747));
        caption.setPadding(0, dp(7), 0, 0);
        node.addView(caption, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return node;
    }

    private View flowConnector() {
        View line = new View(this);
        line.setBackgroundColor(color(com.google.android.material.R.attr.colorOutline, 0xFF777987));
        return line;
    }

    private void showChatOptionsDialog() {
        String[] options = {"Automatic routing", "Text · GGUF", "Code · GGUF", "Vision · LiteRT-LM", "Sequential handoff"};
        int checked = 0;
        String[] keys = {"auto", "text", "code", "vision", "sequence"};
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(routeMode)) checked = i;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Chat options")
                .setSingleChoiceItems(options, checked, (d, which) -> {
                    routeMode = keys[which];
                    d.dismiss();
                    if (currentPage == PAGE_HOME) renderPage();
                    showSnackbar("Routing: " + options[which]);
                })
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            if (busy) dialog.setMessage("A local turn is running. Routing changes apply to the next message.");
        });
        dialog.show();
    }

    private void showPrivacyDialog() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Privacy & session memory")
                .setMessage("Prompts, attached-image references, local model replies, and recent workflow details stay in memory while Fusion is open. They are not persisted by this app and are cleared when the process ends. Fusion does not send chat content or images to a remote AI service. Model downloads are separate user-requested HTTPS downloads saved in app storage.\n\nClear conversation removes the chat, draft, selected image reference, results, and recent activity from this session.")
                .setNegativeButton("Close", null)
                .setPositiveButton("Clear conversation", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (busy) {
                showSnackbar("Wait for the current local turn to finish before clearing.");
                return;
            }
            chatMessages.clear();
            taskDraft = "";
            selectedImage = null;
            selectedImageName = "";
            currentResults.clear();
            sessionHistory.clear();
            dialog.dismiss();
            renderPage();
            showSnackbar("Conversation cleared from this session.");
        }));
        dialog.show();
    }

    private void showSettingsDialog() {
        String[] sections = {"Models & runtimes", "Privacy & session memory", "Appearance", "About Fusion"};
        new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setItems(sections, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        selectPage(PAGE_AGENTS);
                    } else if (which == 1) {
                        showPrivacyDialog();
                    } else if (which == 2) {
                        showAppearanceDialog();
                    } else if (which == 3) {
                        showAboutDialog();
                    }
                })
                .setNegativeButton("Done", null)
                .show();
    }

    private void showAppearanceDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Appearance")
                .setMessage("Fusion follows the Android system DayNight theme and uses Dynamic Color when available, with an indigo fallback. Navigation switches between a bottom bar and a rail based on screen width. Change the device theme in Android Settings.")
                .setPositiveButton("Done", null)
                .show();
    }

    private void showAboutDialog() {
        new AlertDialog.Builder(this)
                .setTitle("About Fusion")
                .setMessage("Fusion is an open-source Android app for local AI and specialist workflows. Text and Code use GGUF models with llama.cpp. Vision uses a separate .litertlm bundle with LiteRT-LM. These model formats are not interchangeable.")
                .setPositiveButton("Done", null)
                .show();
    }

    private void startFlow() {
        if (busy) return;
        String task = taskEditor == null || taskEditor.getText() == null
                ? taskDraft : taskEditor.getText().toString();
        if (task.trim().isEmpty() && selectedImage != null) task = "Describe this image.";
        taskDraft = task;
        if (task.trim().isEmpty() && selectedImage == null) {
            showSnackbar("Enter a task or attach an image.");
            return;
        }
        if (selectedImage != null && ("text".equals(routeMode) || "code".equals(routeMode))) {
            showSnackbar("Text and Code use GGUF and cannot read images. Choose Automatic, Vision, or Sequence, or remove the image.");
            return;
        }
        if ("vision".equals(routeMode) && selectedImage == null) {
            showSnackbar("Attach an image before choosing Vision.");
            return;
        }
        List<String> roles = buildRoute(task);
        String previousConversation = buildConversationContext();
        currentResults.clear();
        rememberChatMessage(ChatMessage.user(task));
        if (resultContainer != null) {
            if (chatMessages.size() == 1) resultContainer.removeAllViews();
            addChatBubble(resultContainer, chatMessages.get(chatMessages.size() - 1));
            scrollConversationToLatest();
        }
        busy = true;
        if (runButton != null) {
            runButton.setEnabled(false);
            runButton.setText("Generating locally…");
        }
        updateCurrentPageStatus("The coordinator is preparing a handoff…");
        orchestrator.run(task, roles, previousConversation,
                selectedImage == null ? "" : selectedImage.toString(), selectedImageName,
                new AgentOrchestrator.Listener() {
            @Override public void onBusyRejected() {
                busy = false;
                updateCurrentPageStatus("A specialist is already active; wait for its result.");
                if (runButton != null) {
                    runButton.setEnabled(true);
                    runButton.setText("Send message");
                }
            }

            @Override public void onStepStarted(String role, int index, int count) {
                updateCurrentPageStatus("Step " + index + " of " + count + " · " + roleName(role)
                        + " is active. The other specialists are waiting.");
                if (runButton != null) runButton.setText("Generating · " + index + "/" + count);
            }

            @Override public void onStepFinished(String role, String result, int index, int count) {
                AgentOrchestrator.StepResult step = new AgentOrchestrator.StepResult(role, result);
                currentResults.add(step);
                ChatMessage response = ChatMessage.assistant(roleName(role), result);
                rememberChatMessage(response);
                if (resultContainer != null) {
                    addChatBubble(resultContainer, response);
                    scrollConversationToLatest();
                }
                updateCurrentPageStatus(roleName(role) + " returned its result to the coordinator.");
            }

            @Override public void onCompleted(List<AgentOrchestrator.StepResult> results) {
                busy = false;
                if (runButton != null) {
                    runButton.setEnabled(true);
                    runButton.setText("Send message");
                }
                taskDraft = "";
                if (taskEditor != null) taskEditor.setText("");
                updateCurrentPageStatus("Local generation complete · " + results.size()
                        + " response(s).");
                sessionHistory.add(0, new SessionEntry(
                        DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(new Date()),
                        roleSummary(results)));
                while (sessionHistory.size() > 20) sessionHistory.remove(sessionHistory.size() - 1);
            }

            @Override public void onFailed(String message) {
                busy = false;
                if (runButton != null) {
                    runButton.setEnabled(true);
                    runButton.setText("Send message");
                }
                ChatMessage errorMessage = ChatMessage.assistant("Fusion", message);
                rememberChatMessage(errorMessage);
                if (resultContainer != null) {
                    addChatBubble(resultContainer, errorMessage);
                    scrollConversationToLatest();
                }
                updateCurrentPageStatus("Could not complete the workflow: " + message);
                showSnackbar(message);
            }
        });
    }

    private List<String> buildRoute(String task) {
        List<String> roles = new ArrayList<>();
        boolean code = looksLikeCode(task);
        if (routeMode.equals("vision")) roles.add("vision");
        else if (routeMode.equals("code")) roles.add("code");
        else if (routeMode.equals("text")) roles.add("text");
        else if (routeMode.equals("auto")) {
            if (selectedImage != null) roles.add("vision");
            else if (code) roles.add("code");
            else roles.add("text");
        } else {
            if (selectedImage != null) roles.add("vision");
            if (code) roles.add("code");
            if (!task.trim().isEmpty()
                    && !(selectedImage != null && "Describe this image.".equals(task))) roles.add("text");
            if (roles.isEmpty()) roles.add("text");
        }
        if (roles.isEmpty()) roles.add("text");
        return roles;
    }

    private boolean looksLikeCode(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        return Pattern.compile("(?s)(\\bfunction\\b|\\bclass\\s+\\w+|\\bdef\\s+\\w+|\\bfn\\s+\\w+|"
                + "\\bconst\\s+\\w+|\\bimport\\s+[\\w.]+|=>|</?[A-Za-z][^>]*>|[{};]\\s*\\R)")
                .matcher(text).find();
    }

    private void addResultCard(AgentOrchestrator.StepResult result, int index) {
        if (resultContainer == null) return;
        MaterialCardView card = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
        LinearLayout body = column();
        body.setPadding(dp(15), dp(14), dp(15), dp(12));
        addText(body, "Turno " + index + " · " + roleName(result.role), 16, true,
                color(com.google.android.material.R.attr.colorPrimaryContainer, 0xFF4655D8), 0, 8);
        TextView report = addText(body, result.result, 14, false,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 8);
        report.setTextIsSelectable(true);
        MaterialButton copy = new MaterialButton(this);
        copy.setText("Copy result");
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Fusion result", result.result));
                showSnackbar("Result copied.");
            }
        });
        body.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        card.addView(body);
        LinearLayout.LayoutParams params = matchWrap();
        params.bottomMargin = dp(10);
        resultContainer.addView(card, params);
    }

    private void addChatBubble(LinearLayout container, ChatMessage message) {
        int background = message.fromUser
                ? color(com.google.android.material.R.attr.colorPrimaryContainer, 0xFFE2E4FF)
                : color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                        color(com.google.android.material.R.attr.colorSurface, Color.WHITE));
        MaterialCardView bubble = card(background);
        LinearLayout body = column();
        body.setPadding(dp(14), dp(10), dp(14), dp(10));
        addText(body, message.fromUser ? "You" : message.speaker, 12, true,
                color(com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF4655D8), 0, 4);
        TextView content = addText(body, message.text, 15, false,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 0);
        content.setMaxWidth(dp(expandedLayout ? 620 : 340));
        content.setTextIsSelectable(true);
        bubble.addView(body);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = message.fromUser ? Gravity.END : Gravity.START;
        params.bottomMargin = dp(8);
        container.addView(bubble, params);
    }

    private void scrollConversationToLatest() {
        if (homeScroll != null) {
            homeScroll.post(() -> homeScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private String buildConversationContext() {
        StringBuilder context = new StringBuilder();
        int first = Math.max(0, chatMessages.size() - 8);
        for (int i = first; i < chatMessages.size(); i++) {
            ChatMessage message = chatMessages.get(i);
            String text = message.text == null ? "" : message.text;
            if (text.length() > 1200) text = text.substring(0, 1200) + "…";
            context.append(message.fromUser ? "User" : message.speaker)
                    .append(": ").append(text).append("\n\n");
        }
        if (context.length() > 6000) return context.substring(context.length() - 6000);
        return context.toString().trim();
    }

    private void rememberChatMessage(ChatMessage message) {
        chatMessages.add(message);
        while (chatMessages.size() > 80) chatMessages.remove(0);
    }

    private void buildAgents(LinearLayout page) {
        addText(page, "Specialists", 30, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 4);
        addText(page, "Manage model files for each role. Fusion automatically uses the newest ready compatible model; Text and Code can share a GGUF.",
                16, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 16);

        MaterialCardView capabilityNotice = card(color(
                com.google.android.material.R.attr.colorSecondaryContainer, 0xFFE8E9F7));
        LinearLayout notice = column();
        notice.setPadding(dp(16), dp(14), dp(16), dp(14));
        addText(notice, "Separate local model formats", 16, true,
                color(com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF262747), 0, 5);
        addText(notice, "Text and Code use .gguf files with llama.cpp. Vision uses a different .litertlm bundle with LiteRT-LM; the formats cannot be interchanged. Vision reads one attached image per request, locally on CPU.",
                14, false, color(com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF262747), 0, 0);
        capabilityNotice.addView(notice);
        page.addView(capabilityNotice, matchWrap());
        addSpace(page, 18);

        List<RoleSpec> roles = Arrays.asList(
                new RoleSpec("vision", "Vision", "Uses a LiteRT-LM .litertlm vision-language model to answer questions about one attached image.", R.drawable.ic_image),
                new RoleSpec("code", "Code", "Uses a local GGUF model to review code and explain changes.", R.drawable.ic_code),
                new RoleSpec("text", "Text", "Uses a local GGUF model to answer questions and write text.", R.drawable.ic_text)
        );
        List<ModelRegistry.ModelItem> registeredModels = ModelRegistry.getAll(this);
        long usedBytes = 0L;
        for (ModelRegistry.ModelItem model : registeredModels) {
            File file = model.filePath == null ? null : new File(model.filePath);
            if (file != null && file.isFile()) usedBytes += file.length();
        }
        long availableBytes = ModelRegistry.modelsDirectory(this).getUsableSpace();
        addText(page, "Model storage · " + humanBytes(usedBytes) + " used · "
                        + humanBytes(availableBytes) + " available on this volume",
                13, true, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 3);
        addText(page, "Managed files stay in Fusion app-specific storage.", 12, false,
                color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 12);

        TextInputLayout searchLayout = new TextInputLayout(this);
        searchLayout.setHint("Search specialists or installed models");
        searchLayout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        TextInputEditText searchInput = new TextInputEditText(searchLayout.getContext());
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setText(modelSearchQuery);
        searchLayout.addView(searchInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(searchLayout, matchWrap());
        addSpace(page, 14);

        LinearLayout catalog = column();
        page.addView(catalog, matchWrap());
        renderModelCatalog(catalog, roles, registeredModels, modelSearchQuery, searchInput);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                modelSearchQuery = s == null ? "" : s.toString();
                renderModelCatalog(catalog, roles, registeredModels, modelSearchQuery, searchInput);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        addText(page, "Model execution stays on-device. Downloads are started by you over HTTPS.",
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
    }

    private void renderModelCatalog(LinearLayout catalog, List<RoleSpec> roles,
                                    List<ModelRegistry.ModelItem> registeredModels,
                                    String rawQuery, TextInputEditText searchInput) {
        catalog.removeAllViews();
        modelStatusViews.clear();
        visibleModels.clear();
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (RoleSpec spec : roles) {
            String format = "vision".equals(spec.key) ? ".litertlm LiteRT-LM" : ".gguf llama.cpp";
            boolean roleMatches = query.isEmpty() || containsText(spec.title, query)
                    || containsText(spec.key, query) || containsText(spec.description, query)
                    || containsText(format, query);
            List<ModelRegistry.ModelItem> matchingModels = new ArrayList<>();
            for (ModelRegistry.ModelItem model : modelsFor(spec.key, registeredModels)) {
                if (roleMatches || containsText(model.name, query) || containsText(model.fileName, query)
                        || containsText(model.format, query)) matchingModels.add(model);
            }
            if (query.isEmpty() || roleMatches || !matchingModels.isEmpty()) {
                addRoleCard(catalog, spec, matchingModels);
                addSpace(catalog, 12);
                shown++;
            }
        }
        if (shown == 0) {
            MaterialCardView emptyCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                    color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
            LinearLayout body = column();
            body.setPadding(dp(16), dp(14), dp(16), dp(14));
            addText(body, "No matching specialists or models", 16, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 5);
            addText(body, "Search by role, model name, file name, or format.", 14, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 8);
            MaterialButton clear = new MaterialButton(this);
            clear.setText("Clear search");
            clear.setOnClickListener(v -> searchInput.setText(""));
            body.addView(clear, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            emptyCard.addView(body);
            catalog.addView(emptyCard, matchWrap());
        }
    }

    private boolean containsText(String value, String query) {
        return value != null && query != null
                && value.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private void addRoleCard(LinearLayout page, RoleSpec spec,
                             List<ModelRegistry.ModelItem> models) {
        MaterialCardView card = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
        LinearLayout body = column();
        body.setPadding(dp(17), dp(16), dp(17), dp(16));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = addText(heading, spec.title, 20, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 0);
        name.setCompoundDrawablesWithIntrinsicBounds(spec.icon, 0, 0, 0);
        name.setCompoundDrawablePadding(dp(10));
        body.addView(heading, matchWrap());
        addText(body, spec.description, 14, false,
                color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 8);
        addText(body, "Model format: " + ("vision".equals(spec.key)
                        ? ".litertlm · LiteRT-LM" : ".gguf · llama.cpp"),
                12, true, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 8);

        if (models.isEmpty()) {
            addText(body, "No " + ("vision".equals(spec.key) ? ".litertlm bundles" : ".gguf models") + " registered", 13, true,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 7);
        }
        for (ModelRegistry.ModelItem model : models) {
            LinearLayout modelRow = new LinearLayout(this);
            modelRow.setOrientation(LinearLayout.VERTICAL);
            modelRow.setPadding(dp(11), dp(9), dp(11), dp(8));
            modelRow.setBackground(tintedRounded(color(com.google.android.material.R.attr.colorSurface,
                    Color.WHITE), dp(12)));
            TextView modelName = addText(modelRow, model.name, 14, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 3);
            String formatLabel = "." + model.format + ("gguf".equals(model.format)
                    ? " · llama.cpp" : " · LiteRT-LM");
            addText(modelRow, "Format: " + formatLabel + " · Capacity: "
                            + ("vision".equals(spec.key) ? "image + text" : "text"),
                    12, true, color(com.google.android.material.R.attr.colorOnSurfaceVariant,
                            Color.DKGRAY), 0, 2);
            File localFile = model.filePath == null ? null : new File(model.filePath);
            String sizeLabel = localFile != null && localFile.exists()
                    ? "File size: " + humanBytes(localFile.length())
                    : (model.expectedBytes > 0 ? "Expected file size: " + humanBytes(model.expectedBytes)
                    : "File size: shown after download");
            addText(modelRow, sizeLabel, 12, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 2);
            TextView status = addText(modelRow, statusFor(model), 12, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
            modelStatusViews.put(model.id, status);
            visibleModels.put(model.id, model);
            MaterialButton remove = new MaterialButton(this);
            remove.setText("Cancel and remove");
            remove.setOnClickListener(v -> removeModel(model));
            modelRow.addView(remove, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            LinearLayout.LayoutParams rowParams = matchWrap();
            rowParams.bottomMargin = dp(7);
            body.addView(modelRow, rowParams);
        }

        MaterialButton add = new MaterialButton(this);
        add.setText("vision".equals(spec.key) ? "Add .litertlm Vision model" : "Add .gguf model");
        add.setIconResource(R.drawable.ic_download);
        add.setEnabled(true);
        add.setOnClickListener(v -> showAddModelDialog(spec));
        body.addView(add, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        card.addView(body);
        page.addView(card, matchWrap());
    }

    private List<ModelRegistry.ModelItem> modelsFor(String role,
                                                   List<ModelRegistry.ModelItem> registeredModels) {
        List<ModelRegistry.ModelItem> result = new ArrayList<>();
        for (ModelRegistry.ModelItem model : registeredModels) {
            if (role.equals(model.role)) result.add(model);
        }
        return result;
    }

    private void showAddModelDialog(RoleSpec spec) {
        LinearLayout form = column();
        form.setPadding(dp(22), dp(8), dp(22), dp(2));
        TextInputLayout nameBox = new TextInputLayout(this);
        nameBox.setHint("Name (optional)");
        nameBox.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        TextInputEditText nameInput = new TextInputEditText(nameBox.getContext());
        nameInput.setSingleLine(true);
        if ("vision".equals(spec.key)) nameInput.setText("SmolVLM2-500M · LiteRT-LM");
        else nameInput.setText("Qwen2.5 0.5B Instruct · Q4_K_M");
        nameBox.addView(nameInput);
        form.addView(nameBox, matchWrap());
        addSpace(form, 12);

        TextInputLayout urlBox = new TextInputLayout(this);
        String requiredExtension = "vision".equals(spec.key) ? ".litertlm" : ".gguf";
        urlBox.setHint("Direct HTTPS URL to the " + requiredExtension + " file");
        urlBox.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        TextInputEditText urlInput = new TextInputEditText(urlBox.getContext());
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if ("vision".equals(spec.key)) {
            urlInput.setText(DEFAULT_VISION_MODEL_URL);
        } else {
            urlInput.setText("https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/"
                    + "qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true");
        }
        urlBox.addView(urlInput);
        form.addView(urlBox, matchWrap());
        addSpace(form, 8);
        String setupGuidance = "vision".equals(spec.key)
                ? "The prefilled SmolVLM2 bundle is exactly 363,085,824 bytes (~346 MiB); other .litertlm bundles may differ. It is not a GGUF. Fusion stores one app-private model copy and temporarily stages the selected image. Its CPU run used about 0.90 GB process memory on a Galaxy S26; this tablet is untested. Allow extra runtime/cache space."
                : "The prefilled Qwen Q4_K_M file is 491.4 MB (~469 MiB). Plan for about 590 MB of free RAM during inference, plus Android overhead. Other GGUFs may be larger.";
        addText(form, setupGuidance + " Downloads use Wi-Fi and are saved in Fusion's app storage.",
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add for " + spec.title)
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = urlInput.getText() == null ? "" : urlInput.getText().toString().trim();
            String display = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
            Uri uri;
            try {
                uri = Uri.parse(url);
            } catch (Exception error) {
                urlBox.setError("Invalid URL.");
                return;
            }
            String path = uri.getLastPathSegment();
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                urlBox.setError("Only HTTPS links are supported.");
                return;
            }
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(requiredExtension)) {
                urlBox.setError("Use a direct link to a file ending in " + requiredExtension + ".");
                return;
            }
            try {
                String safeBase = path.replaceAll("[^A-Za-z0-9._-]", "_");
                String fileName = UUID.randomUUID().toString().substring(0, 8) + "_" + safeBase;
                File destination = new File(ModelRegistry.modelsDirectory(this), fileName);
                DownloadManager.Request request = new DownloadManager.Request(uri);
                request.setTitle("Fusion model · " + spec.title);
                request.setDescription("Download requested by the user");
                request.setMimeType("application/octet-stream");
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setAllowedOverMetered(false);
                request.setAllowedOverRoaming(false);
                request.setDestinationInExternalFilesDir(this, "models", fileName);
                DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (manager == null) throw new IllegalStateException("DownloadManager is unavailable.");
                long downloadId = manager.enqueue(request);
                ModelRegistry.ModelItem item = new ModelRegistry.ModelItem();
                item.id = UUID.randomUUID().toString();
                item.role = spec.key;
                item.format = ModelRegistry.formatForRole(spec.key);
                item.name = display.isEmpty() ? safeBase : display;
                item.fileName = fileName;
                item.filePath = destination.getAbsolutePath();
                item.downloadId = downloadId;
                item.addedAt = System.currentTimeMillis();
                if ("vision".equals(spec.key) && DEFAULT_VISION_MODEL_URL.equals(url)) {
                    item.expectedBytes = DEFAULT_VISION_MODEL_BYTES;
                    item.expectedSha256 = DEFAULT_VISION_MODEL_SHA256;
                }
                ModelRegistry.add(this, item);
                dialog.dismiss();
                showSnackbar("Download started. Monitor its progress in Agents.");
                renderPage();
                handler.postDelayed(pollModels, 400L);
            } catch (Exception error) {
                urlBox.setError(error.getMessage() == null ? "Could not start the download." : error.getMessage());
            }
        }));
        dialog.show();
    }

    private void updateModelStatusLabels() {
        for (Map.Entry<String, ModelRegistry.ModelItem> entry : visibleModels.entrySet()) {
            TextView label = modelStatusViews.get(entry.getKey());
            if (label != null) label.setText(statusFor(entry.getValue()));
        }
    }

    private String statusFor(ModelRegistry.ModelItem model) {
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (manager == null || model.downloadId < 0) return "Status unavailable";
        Cursor cursor = null;
        try {
            cursor = manager.query(new DownloadManager.Query().setFilterById(model.downloadId));
            if (cursor == null || !cursor.moveToFirst()) return "Download not found";
            int statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
            int reasonCol = cursor.getColumnIndex(DownloadManager.COLUMN_REASON);
            int gotCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
            int totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
            int status = statusCol >= 0 ? cursor.getInt(statusCol) : -1;
            long got = gotCol >= 0 ? cursor.getLong(gotCol) : 0L;
            long total = totalCol >= 0 ? cursor.getLong(totalCol) : -1L;
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                File file = new File(model.filePath);
                if (file.exists() && model.expectedBytes > 0 && file.length() != model.expectedBytes) {
                    return "Download size mismatch · expected " + humanBytes(model.expectedBytes);
                }
                return file.exists() ? "Downloaded · " + humanBytes(file.length()) : "Download complete, but the file was not found";
            }
            if (status == DownloadManager.STATUS_FAILED) {
                int reason = reasonCol >= 0 ? cursor.getInt(reasonCol) : 0;
                return "Download failed · code " + reason;
            }
            if (status == DownloadManager.STATUS_PAUSED) return "Download paused";
            if (status == DownloadManager.STATUS_RUNNING && total > 0) {
                int percent = (int) Math.min(100, (got * 100L) / total);
                return "Downloading · " + percent + "% (" + humanBytes(got) + " of " + humanBytes(total) + ")";
            }
            return "Downloading · " + humanBytes(got);
        } catch (Exception error) {
            return "Status unavailable";
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void removeModel(ModelRegistry.ModelItem model) {
        new AlertDialog.Builder(this)
                .setTitle("Remove " + model.name + "?")
                .setMessage("Any active download will be canceled, and Fusion will delete only the file it saved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) -> {
                    try {
                        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                        if (manager != null) manager.remove(model.downloadId);
                    } catch (Exception ignored) { }
                    ModelRegistry.remove(this, model.id, true);
                    renderPage();
                    showSnackbar("Model removed from Fusion.");
                }).show();
    }

    private void registerDownloadReceiver() {
        downloadReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (currentPage == PAGE_AGENTS) {
                    renderPage();
                    handler.postDelayed(pollModels, 300L);
                }
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(downloadReceiver, filter);
        }
    }

    private void buildHistory(LinearLayout page) {
        addText(page, "Activity", 30, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 4);
        addText(page, "Results from this session. Fusion does not save your prompts or responses.",
                16, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 18);
        if (sessionHistory.isEmpty()) {
            MaterialCardView emptyCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                    color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
            LinearLayout body = column();
            body.setPadding(dp(18), dp(18), dp(18), dp(18));
            addText(body, "No results yet", 18, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 6);
            addText(body, "After you try a workflow, you'll see which specialists participated and when.",
                    14, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
            emptyCard.addView(body);
            page.addView(emptyCard, matchWrap());
            return;
        }
        for (SessionEntry entry : sessionHistory) {
            MaterialCardView card = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                    color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
            LinearLayout body = column();
            body.setPadding(dp(16), dp(14), dp(16), dp(14));
            addText(body, "Workflow · " + entry.time, 16, true,
                    color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 5);
            addText(body, entry.roles, 14, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
            card.addView(body);
            LinearLayout.LayoutParams params = matchWrap();
            params.bottomMargin = dp(10);
            page.addView(card, params);
        }
    }

    private void updateCurrentPageStatus(String message) {
        if (flowStatus != null) flowStatus.setText(message);
    }

    private void showSnackbar(String message) {
        if (appRoot != null) Snackbar.make(appRoot, message, Snackbar.LENGTH_LONG).show();
        else Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private String queryDisplayName(Uri uri) {
        String result = "Selected image";
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0 && !cursor.isNull(index)) result = cursor.getString(index);
            }
        } catch (Exception ignored) { }
        return result;
    }

    private String roleName(String role) {
        if ("vision".equals(role)) return "Vision";
        if ("code".equals(role)) return "Code";
        return "Text";
    }

    private String roleSummary(List<AgentOrchestrator.StepResult> results) {
        StringBuilder value = new StringBuilder();
        for (AgentOrchestrator.StepResult result : results) {
            if (value.length() > 0) value.append(" → ");
            value.append(roleName(result.role));
        }
        return value.toString();
    }

    private TextView addText(LinearLayout parent, String value, int sizeSp, boolean bold,
                             int textColor, int startMarginDp, int bottomMarginDp) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(textColor);
        if (bold) text.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setLineSpacing(dp(2), 1.0f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = dp(startMarginDp);
        params.bottomMargin = dp(bottomMarginDp);
        parent.addView(text, params);
        return text;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return layout;
    }

    private MaterialCardView card(int backgroundColor) {
        MaterialCardView view = new MaterialCardView(this);
        view.setCardBackgroundColor(backgroundColor);
        view.setRadius(dp(20));
        view.setCardElevation(0f);
        view.setStrokeWidth(dp(1));
        view.setStrokeColor(color(com.google.android.material.R.attr.colorOutlineVariant, 0xFFDDDEE7));
        view.setUseCompatPadding(false);
        return view;
    }

    private android.graphics.drawable.GradientDrawable tintedRounded(int fill, int radius) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addSpace(LinearLayout parent, int heightDp) {
        View space = new View(this);
        parent.addView(space, new LinearLayout.LayoutParams(1, dp(heightDp)));
    }

    private int color(int attr, int fallback) {
        return MaterialColors.getColor(this, attr, fallback);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String humanBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    @Override protected void onResume() {
        super.onResume();
        if (currentPage == PAGE_AGENTS) handler.postDelayed(pollModels, 300L);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(pollModels);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (downloadReceiver != null) {
            try { unregisterReceiver(downloadReceiver); } catch (Exception ignored) { }
        }
        if (orchestrator != null) orchestrator.shutdown();
        super.onDestroy();
    }

    private static final class RoleSpec {
        final String key;
        final String title;
        final String description;
        final int icon;
        RoleSpec(String key, String title, String description, int icon) {
            this.key = key;
            this.title = title;
            this.description = description;
            this.icon = icon;
        }
    }

    private static final class ChatMessage {
        final String speaker;
        final String text;
        final boolean fromUser;

        private ChatMessage(String speaker, String text, boolean fromUser) {
            this.speaker = speaker;
            this.text = text;
            this.fromUser = fromUser;
        }

        static ChatMessage user(String text) {
            return new ChatMessage("You", text, true);
        }

        static ChatMessage assistant(String speaker, String text) {
            return new ChatMessage(speaker, text, false);
        }
    }

    private static final class SessionEntry {
        final String time;
        final String roles;
        SessionEntry(String time, String roles) {
            this.time = time;
            this.roles = roles;
        }
    }
}

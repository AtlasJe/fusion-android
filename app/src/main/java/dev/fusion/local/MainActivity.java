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

/** Fusion's Android prototype UI. No generative model runtime is bundled. */
public class MainActivity extends AppCompatActivity {
    private static final int PAGE_HOME = 10;
    private static final int PAGE_AGENTS = 20;
    private static final int PAGE_HISTORY = 30;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<AgentOrchestrator.StepResult> currentResults = new ArrayList<>();
    private final List<SessionEntry> sessionHistory = new ArrayList<>();
    private final Map<String, TextView> modelStatusViews = new HashMap<>();
    private final Map<String, ModelRegistry.ModelItem> visibleModels = new HashMap<>();

    private AgentOrchestrator orchestrator;
    private ActivityResultLauncher<String[]> imagePicker;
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
        imagePicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null) return;
            selectedImage = uri;
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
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

    private void buildShell() {
        appRoot = new LinearLayout(this);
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
        toolbar.setSubtitle("Local coordination · demo mode");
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

        if (navigationRail != null && navigationRail.getSelectedItemId() != currentPage) {
            navigationRail.setSelectedItemId(currentPage);
        }
        if (bottomNavigation != null && bottomNavigation.getSelectedItemId() != currentPage) {
            bottomNavigation.setSelectedItemId(currentPage);
        }
    }

    private void buildHome(LinearLayout page) {
        addText(page, "What would you like to solve?", 30, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 4);
        addText(page, "A coordinator assigns the work and waits for each result before continuing.",
                16, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 18);

        MaterialCardView demoNotice = card(color(com.google.android.material.R.attr.colorSecondaryContainer, 0xFFE8E9F7));
        LinearLayout noticeBody = column();
        noticeBody.setPadding(dp(16), dp(14), dp(16), dp(14));
        addText(noticeBody, "DEMO MODE", 13, true,
                color(com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF262747), 0, 5);
        addText(noticeBody, "This APK does not run AI models yet. Try the workflow and local analyzers; the Agents section only downloads and registers GGUF files.",
                14, false, color(com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF262747), 0, 0);
        demoNotice.addView(noticeBody);
        page.addView(demoNotice, matchWrap());
        addSpace(page, 18);

        addText(page, "How Fusion works", 19, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 9);
        page.addView(buildFlowStrip(), matchWrap());
        addSpace(page, 18);

        MaterialCardView taskCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
        LinearLayout taskBody = column();
        taskBody.setPadding(dp(18), dp(18), dp(18), dp(18));
        addText(taskBody, "New task", 20, true,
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
                {"vision", "Image"}, {"sequence", "Sequence"}
        };
        for (String[] choice : choices) {
            Chip chip = new Chip(this);
            chip.setText(choice[1]);
            chip.setCheckable(true);
            chip.setClickable(true);
            chip.setTag(choice[0]);
            chip.setTextSize(14);
            chip.setOnCheckedChangeListener((button, checked) -> {
                if (checked) routeMode = String.valueOf(button.getTag());
            });
            chipGroup.addView(chip, new ChipGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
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
        attachButton.setOnClickListener(v -> imagePicker.launch(new String[]{"image/*"}));
        fileRow.addView(attachButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        attachedImageLabel = addText(fileRow,
                selectedImageName.isEmpty() ? "Optional" : selectedImageName,
                13, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 12, 0);
        taskBody.addView(fileRow, matchWrap());

        addSpace(taskBody, 17);
        runButton = new MaterialButton(this);
        runButton.setText(busy ? "Specialist working…" : "Try local workflow");
        runButton.setIconResource(R.drawable.ic_agents);
        runButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        runButton.setCornerRadius(dp(16));
        runButton.setEnabled(!busy);
        runButton.setOnClickListener(v -> startFlow());
        taskBody.addView(runButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        taskCard.addView(taskBody);
        page.addView(taskCard, matchWrap());

        addSpace(page, 18);
        addText(page, "Current turn", 19, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 8);
        MaterialCardView statusCard = card(color(com.google.android.material.R.attr.colorSurfaceContainerLow,
                color(com.google.android.material.R.attr.colorSurface, Color.WHITE)));
        LinearLayout statusBody = column();
        statusBody.setPadding(dp(15), dp(13), dp(15), dp(13));
        flowStatus = addText(statusBody,
                busy ? "The coordinator is waiting for the active specialist…" : "No tasks running.",
                14, false, color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 0);
        statusCard.addView(statusBody);
        page.addView(statusCard, matchWrap());

        addSpace(page, 18);
        addText(page, "Results", 19, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 8);
        resultContainer = column();
        if (currentResults.isEmpty()) {
            TextView empty = addText(resultContainer, "Specialist results will appear here.",
                    14, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
            empty.setPadding(dp(2), dp(5), dp(2), dp(8));
        } else {
            for (AgentOrchestrator.StepResult result : currentResults) addResultCard(result, currentResults.indexOf(result) + 1);
        }
        page.addView(resultContainer, matchWrap());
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

    private void startFlow() {
        if (busy) return;
        String task = taskEditor == null || taskEditor.getText() == null
                ? taskDraft : taskEditor.getText().toString();
        taskDraft = task;
        if (task.trim().isEmpty() && selectedImage == null) {
            showSnackbar("Enter a task or attach an image.");
            return;
        }
        List<String> roles = buildRoute(task);
        currentResults.clear();
        if (resultContainer != null) resultContainer.removeAllViews();
        busy = true;
        if (runButton != null) {
            runButton.setEnabled(false);
            runButton.setText("Specialist working…");
        }
        updateCurrentPageStatus("The coordinator is preparing a handoff…");
        if (resultContainer != null) {
            addText(resultContainer, "Waiting for the first result…", 14, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
        }

        orchestrator.run(task, selectedImage, roles, new AgentOrchestrator.Listener() {
            @Override public void onBusyRejected() {
                busy = false;
                updateCurrentPageStatus("A specialist is already active; wait for its result.");
                if (runButton != null) runButton.setEnabled(true);
            }

            @Override public void onStepStarted(String role, int index, int count) {
                updateCurrentPageStatus("Turno " + index + " of " + count + " · " + roleName(role)
                        + " is active. The other specialists are waiting.");
                if (runButton != null) runButton.setText("Turno " + index + " of " + count);
            }

            @Override public void onStepFinished(String role, String result, int index, int count) {
                AgentOrchestrator.StepResult step = new AgentOrchestrator.StepResult(role, result);
                currentResults.add(step);
                if (resultContainer != null) {
                    if (index == 1) resultContainer.removeAllViews();
                    addResultCard(step, index);
                }
                updateCurrentPageStatus(roleName(role) + " returned its result to the coordinator.");
            }

            @Override public void onCompleted(List<AgentOrchestrator.StepResult> results) {
                busy = false;
                if (runButton != null) {
                    runButton.setEnabled(true);
                    runButton.setText("Try local workflow");
                }
                updateCurrentPageStatus("Sequential workflow complete · " + results.size()
                        + " result(s) · demo mode.");
                sessionHistory.add(0, new SessionEntry(
                        DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(new Date()),
                        roleSummary(results)));
                while (sessionHistory.size() > 20) sessionHistory.remove(sessionHistory.size() - 1);
            }

            @Override public void onFailed(String message) {
                busy = false;
                if (runButton != null) {
                    runButton.setEnabled(true);
                    runButton.setText("Try local workflow");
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
            if (!task.trim().isEmpty() || roles.isEmpty()) roles.add("text");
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

    private void buildAgents(LinearLayout page) {
        addText(page, "Specialists", 30, true,
                color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 0, 4);
        addText(page, "Assign a GGUF file to each role. You can download or remove it at any time.",
                16, false, color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 16);

        MaterialCardView runtimeNotice = card(color(com.google.android.material.R.attr.colorErrorContainer, 0xFFFFE8E7));
        LinearLayout notice = column();
        notice.setPadding(dp(16), dp(14), dp(16), dp(14));
        addText(notice, "Inference engine not included", 16, true,
                color(com.google.android.material.R.attr.colorOnErrorContainer, 0xFF4D1714), 0, 5);
        addText(notice, "Downloads are stored locally, but this version still cannot load or run them. Do not download large files expecting AI responses.",
                14, false, color(com.google.android.material.R.attr.colorOnErrorContainer, 0xFF4D1714), 0, 0);
        runtimeNotice.addView(notice);
        page.addView(runtimeNotice, matchWrap());
        addSpace(page, 18);

        List<RoleSpec> roles = Arrays.asList(
                new RoleSpec("vision", "Vision", "Designed for visual inspection; the demo only reads the file type, size, and dimensions.", R.drawable.ic_image),
                new RoleSpec("code", "Code", "Designed for code review; the demo counts lines and checks for basic indicators.", R.drawable.ic_code),
                new RoleSpec("text", "Text", "Designed for writing and summarizing; the demo calculates statistics but does not generate text.", R.drawable.ic_text)
        );
        for (RoleSpec spec : roles) {
            addRoleCard(page, spec);
            addSpace(page, 12);
        }
        MaterialButton privacy = new MaterialButton(this);
        privacy.setText("Task data stays on your device");
        privacy.setEnabled(false);
        privacy.setIconResource(R.drawable.ic_download);
        page.addView(privacy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
    }

    private void addRoleCard(LinearLayout page, RoleSpec spec) {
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

        List<ModelRegistry.ModelItem> models = modelsFor(spec.key);
        if (models.isEmpty()) {
            addText(body, "No models registered", 13, true,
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
            TextView status = addText(modelRow, statusFor(model), 12, false,
                    color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY), 0, 0);
            modelStatusViews.put(model.id, status);
            visibleModels.put(model.id, model);
            MaterialButton remove = new MaterialButton(this);
            remove.setText("Cancel and remove");
            remove.setOnClickListener(v -> removeModel(model));
            modelRow.addView(remove, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
            LinearLayout.LayoutParams rowParams = matchWrap();
            rowParams.bottomMargin = dp(7);
            body.addView(modelRow, rowParams);
        }

        MaterialButton add = new MaterialButton(this);
        add.setText("Add GGUF model");
        add.setIconResource(R.drawable.ic_download);
        add.setOnClickListener(v -> showAddModelDialog(spec));
        body.addView(add, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        card.addView(body);
        page.addView(card, matchWrap());
    }

    private List<ModelRegistry.ModelItem> modelsFor(String role) {
        List<ModelRegistry.ModelItem> result = new ArrayList<>();
        for (ModelRegistry.ModelItem model : ModelRegistry.getAll(this)) {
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
        nameBox.addView(nameInput);
        form.addView(nameBox, matchWrap());
        addSpace(form, 12);

        TextInputLayout urlBox = new TextInputLayout(this);
        urlBox.setHint("Direct HTTPS URL to the .gguf file");
        urlBox.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        TextInputEditText urlInput = new TextInputEditText(urlBox.getContext());
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlBox.addView(urlInput);
        form.addView(urlBox, matchWrap());
        addSpace(form, 8);
        addText(form, "The file may be several GB. Check the link and available storage before starting. Downloads are saved in Fusion's app storage.",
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
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".gguf")) {
                urlBox.setError("Use a direct link to a file ending in .gguf.");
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
                item.name = display.isEmpty() ? safeBase : display;
                item.fileName = fileName;
                item.filePath = destination.getAbsolutePath();
                item.downloadId = downloadId;
                item.addedAt = System.currentTimeMillis();
                ModelRegistry.add(this, item);
                dialog.dismiss();
                showSnackbar("Download started. This version still cannot run the model.");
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

    private static final class SessionEntry {
        final String time;
        final String roles;
        SessionEntry(String time, String roles) {
            this.time = time;
            this.roles = roles;
        }
    }
}

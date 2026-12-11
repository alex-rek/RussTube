package ru.tubetv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONObject;

import java.util.ArrayList;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Touch-first RussTube interface; search, stores and playback are shared with TV. */
public final class MobileBrowseActivity extends Activity {
    private static final int VOICE_SEARCH_REQUEST = 7143;
    private static final int EXPORT_LIBRARY_REQUEST = 7144;
    private static final int IMPORT_LIBRARY_REQUEST = 7145;
    private static final int EXPORT_TV_CHANNELS = 7146;
    private static final int IMPORT_TV_CHANNELS = 7147;
    private enum Page { HOME, SEARCH, FILMS, LIVE, SUBSCRIPTIONS, LIBRARY, HISTORY, FAVORITES, CHANNELS, POPULAR, SETTINGS }
    private enum FilmGroup { ALL, RUTUBE, VK, OK }
    private enum LiveGroup { ALL, RUTUBE_TV, VK_TV, OK_TV }
    private int BACKGROUND;
    private int PANEL;
    private int SECONDARY;
    private int ACCENT;
    private int primary;
    private static final Page[] TABS = {Page.HOME, Page.FILMS, Page.LIVE, Page.SUBSCRIPTIONS, Page.LIBRARY};
    private static final String[] TAB_LABELS = {"Главная", "Фильмы", "В эфире", "Подписки", "Вы"};
    private static final String[] TAB_ICONS = {"home", "films", "live", "subscriptions", "history"};

    private final ThreadPoolExecutor io = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128));
    private final List<Future<?>> jobs = new ArrayList<>();
    private final List<VideoItem> items = new ArrayList<>();
    private final List<VideoItem> baseItems = new ArrayList<>();
    private final List<VideoItem> candidates = new ArrayList<>();
    private final List<VideoItem> subscriptionCandidates = new ArrayList<>();
    private final List<VideoItem> history = new ArrayList<>();
    private final List<VideoItem> homeDisplayedItems = new ArrayList<>();
    private String homeCacheSignature;
    private String homeScrollKey;
    private boolean homeSkipNetwork;
    private boolean homeForceNetwork;
    private FilmGroup filmGroup = FilmGroup.ALL;
    private LiveGroup liveGroup = LiveGroup.ALL;
    private final List<String> failed = new ArrayList<>();
    private final FeedRepository repository = new FeedRepository();
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private final Runnable renderResults = () -> {
        long started = android.os.SystemClock.elapsedRealtime();
        rebuildResults();
        if (BuildConfig.DEBUG) android.util.Log.i("RussTubeMobilePerf", "renderResultsMs="
                + (android.os.SystemClock.elapsedRealtime() - started) + " cards=" + items.size());
    };
    private float pullStartY;
    private boolean pullFromTop;
    private Page page = Page.HOME;
    private VideoItem activeChannel;
    private int generation;
    private int pending;
    private boolean firstResume = true;
    private UpdateCoordinator updates;
    private boolean skipResumeReload;
    private String searchQuery = "";
    private Runnable queuedSearch;
    private boolean syncingSearchText;
    private VideoSort.Mode sortMode = VideoSort.Mode.NEWEST;
    private TextView heading;
    private LinearLayout header;
    private FrameLayout headerContainer;
    private LinearLayout toolbar;
    private HorizontalScrollView landscapeControls;
    private EditText landscapeQuery;
    private TextView landscapeSortButton;
    private TextView status;
    private TextView empty;
    private LinearLayout searchRow;
    private LinearLayout actions;
    private HorizontalScrollView actionsScroller;
    private LinearLayout sortRow;
    private LinearLayout summaryRow;
    private TextView sortButton;
    private HorizontalScrollView topics;
    private EditText query;
    private GridView list;
    private TvHomeRows tabletHomeRows;
    private final Map<String, List<VideoItem>> tabletDisplayedRows = new LinkedHashMap<>();
    private FeedAdapter adapter;
    private MobileSettingsPanel settingsPanel;
    private LinearLayout navigation;
    private LinearLayout tabletRail;
    private LinearLayout layoutRoot;
    private ImageView themeImage;
    private LinearLayout topChrome;
    private ValueAnimator chromeAnimator;
    private float chromeHiddenFraction;
    private boolean chromeHidden;
    private int scrollDistance;
    private int listScrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
    private int lastVisiblePosition = -1;
    private int lastVisibleTop;
    private float lastTouchRawY;
    private int pendingFingerScroll;
    private float chromeToggleRawY;
    private boolean chromeToggledThisGesture;

    @Override protected void onCreate(Bundle state) {
        if (TvAppearancePreferences.theme(this) == 2) setTheme(R.style.AppThemeLight);
        super.onCreate(state);
        BACKGROUND = TvAppearancePreferences.background(this);
        PANEL = TvAppearancePreferences.surface(this);
        SECONDARY = TvAppearancePreferences.secondary(this);
        ACCENT = TvAppearancePreferences.accent(this);
        primary = TvAppearancePreferences.text(this);
        updates = new UpdateCoordinator(this);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        sortMode = FeedSortPreferences.get(this, page.name());
        setContentView(createContent());
        if (state != null) {
            try { page = Page.valueOf(state.getString("page", "HOME")); }
            catch (IllegalArgumentException ignored) { page = Page.HOME; }
            try { filmGroup = FilmGroup.valueOf(state.getString("film_group", "ALL")); }
            catch (IllegalArgumentException ignored) { filmGroup = FilmGroup.ALL; }
            try { liveGroup = LiveGroup.valueOf(state.getString("live_group", "ALL")); }
            catch (IllegalArgumentException ignored) { liveGroup = LiveGroup.ALL; }
            searchQuery = state.getString("query", "");
            query.setText(searchQuery);
        }
        String channel = getIntent().getStringExtra("channel");
        if (channel != null) {
            try { showChannel(VideoJson.decode(new JSONObject(channel))); return; }
            catch (Exception ignored) { /* Open the regular feed if external data is invalid. */ }
        }
        show(page);
    }

    private View createContent() {
        LinearLayout root = new LinearLayout(this);
        layoutRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.TRANSPARENT);
        topChrome = new LinearLayout(this);
        topChrome.setOrientation(LinearLayout.VERTICAL);
        root.addView(topChrome, size(-1, -2));

        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(16), 0, dp(12), 0);
        FrameLayout brandFrame = new FrameLayout(this);
        ImageView brand = new ImageView(this);
        brand.setImageResource(R.drawable.mobile_wordmark);
        brand.setScaleType(ImageView.ScaleType.FIT_START);
        brand.setContentDescription("RussTube");
        brandFrame.addView(brand, new FrameLayout.LayoutParams(-1, -1));
        toolbar.addView(brandFrame, new LinearLayout.LayoutParams(0, dp(64), 1));
        TextView search = icon("search", "Поиск", () -> show(Page.SEARCH));
        toolbar.addView(search, size(46, 46));
        TextView refresh = label("↻", 30, ACCENT);
        refresh.setGravity(Gravity.CENTER);
        refresh.setContentDescription("Обновить");
        refresh.setOnClickListener(v -> refresh());
        toolbar.addView(refresh, size(42, 46));
        header.addView(toolbar, size(-1, 64));

        landscapeControls = new HorizontalScrollView(this);
        landscapeControls.setHorizontalScrollBarEnabled(false);
        LinearLayout compactRow = new LinearLayout(this);
        compactRow.setGravity(Gravity.CENTER_VERTICAL);
        compactRow.setPadding(dp(10), 0, dp(10), 0);
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final Page target = TABS[i];
            compactAction(compactRow, TAB_LABELS[i], () -> show(target));
        }
        landscapeQuery = new EditText(this);
        landscapeQuery.setSingleLine(true);
        landscapeQuery.setTextSize(14);
        landscapeQuery.setTextColor(primary);
        landscapeQuery.setHintTextColor(SECONDARY);
        landscapeQuery.setHint("Поиск видео");
        landscapeQuery.setPadding(dp(10), 0, dp(10), 0);
        landscapeQuery.setBackground(round(PANEL, 10));
        landscapeQuery.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        landscapeQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                query.setText(landscapeQuery.getText());
                submitSearch();
                return true;
            }
            return false;
        });
        compactRow.addView(landscapeQuery, size(230, 42));
        TextView landscapeVoice = icon("mic", "Голосовой поиск", this::startVoiceSearch);
        landscapeVoice.setBackground(round(PANEL, 9));
        LinearLayout.LayoutParams voiceParams = size(44, 42);
        voiceParams.rightMargin = dp(8);
        compactRow.addView(landscapeVoice, voiceParams);
        String[] quick = {"Популярное", "Новости", "Наука", "Музыка", "Игры", "Спорт"};
        for (String value : quick) compactAction(compactRow, value, () -> {
            if ("Популярное".equals(value)) show(Page.POPULAR);
            else { searchQuery = value; query.setText(value); landscapeQuery.setText(value); show(Page.SEARCH); }
        });
        landscapeSortButton = compactAction(compactRow, "", this::chooseSort);
        compactAction(compactRow, "История", () -> show(Page.HISTORY));
        compactAction(compactRow, "Избранное", () -> show(Page.FAVORITES));
        compactAction(compactRow, "Настройки", this::settings);
        landscapeControls.addView(compactRow);
        topChrome.addView(landscapeControls, size(-1, 52));

        searchRow = new LinearLayout(this);
        searchRow.setBaselineAligned(false);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(dp(16), dp(4), dp(16), dp(4));
        query = new EditText(this);
        query.setSingleLine(true);
        query.setTextSize(16);
        query.setTextColor(primary);
        query.setHintTextColor(SECONDARY);
        query.setHint("Видео или канал на всех платформах");
        query.setPadding(dp(14), 0, dp(10), 0);
        query.setBackground(MobileAuroraTheme.stroke(PANEL, dp(12),
                0xff31506a, dp(1)));
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                submitSearch(); return true;
            }
            return false;
        });
        searchRow.addView(query, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView voice = icon("mic", "Голосовой поиск", this::startVoiceSearch);
        searchRow.addView(voice, size(48, 48));
        topChrome.addView(searchRow, size(-1, 66));
        watchQuery(query, landscapeQuery);
        watchQuery(landscapeQuery, query);

        heading = label("", MobileAuroraTheme.HEADING_SP, primary);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        if (TvAppearancePreferences.theme(this) != 2)
            heading.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        heading.setPadding(dp(16), 0, dp(16), dp(3));
        header.addView(heading, size(-1, 42));
        headerContainer = new FrameLayout(this);
        headerContainer.addView(header, new FrameLayout.LayoutParams(-1, -1));
        topChrome.addView(headerContainer, 0, size(-1, 106));

        topics = new HorizontalScrollView(this);
        topics.setHorizontalScrollBarEnabled(false);
        LinearLayout topicRow = new LinearLayout(this);
        topicRow.setPadding(dp(14), dp(1), dp(14), dp(10));
        String[] labels = {"Популярное", "Новости", "Наука", "Музыка", "Игры", "Спорт", "Путешествия"};
        String[] symbols = {"✦", "▣", "⚗", "♫", "✥", "●", "◇"};
        for (int i = 0; i < labels.length; i++) {
            String value = labels[i];
            TextView chip = label(symbols[i] + "  " + value,
                    MobileAuroraTheme.CHIP_SP, primary);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setBackground(MobileAuroraTheme.stroke(i == 0
                    ? TvAppearancePreferences.focus(this) : PANEL,
                    dp(12), i == 0 ? ACCENT : SECONDARY, dp(1)));
            LinearLayout.LayoutParams params = size(-2, 38);
            params.rightMargin = dp(8);
            topicRow.addView(chip, params);
            chip.setOnClickListener(v -> {
                if ("Популярное".equals(value)) show(Page.POPULAR);
                else { searchQuery = value; query.setText(value); show(Page.SEARCH); }
            });
        }
        topics.addView(topicRow);
        topChrome.addView(topics, size(-1, 50));

        actions = new LinearLayout(this);
        actions.setPadding(dp(16), 0, dp(16), dp(4));
        actionsScroller = new HorizontalScrollView(this);
        actionsScroller.setHorizontalScrollBarEnabled(false);
        actionsScroller.addView(actions);
        topChrome.addView(actionsScroller, size(-1, 49));
        summaryRow = new LinearLayout(this);
        summaryRow.setGravity(Gravity.CENTER_VERTICAL);
        sortRow = new LinearLayout(this);
        sortRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        sortRow.setPadding(0, 0, dp(16), 0);
        sortButton = label("", 13, primary);
        sortButton.setGravity(Gravity.CENTER);
        sortButton.setPadding(dp(14), 0, dp(14), 0);
        sortButton.setBackground(round(PANEL, 12));
        sortButton.setOnClickListener(v -> chooseSort());
        sortRow.addView(sortButton, size(-2, 38));
        status = label("", 12, SECONDARY);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(16), 0, dp(8), 0);
        summaryRow.addView(status, new LinearLayout.LayoutParams(0, dp(38), 1));
        summaryRow.addView(sortRow, size(-2, 48));
        topChrome.addView(summaryRow, size(-1, 48));

        FrameLayout feed = new FrameLayout(this);
        list = new GridView(this);
        list.setNumColumns(1);
        list.setHorizontalSpacing(dp(14));
        list.setVerticalSpacing(dp(16));
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(dp(14), 0, dp(14), dp(18));
        adapter = new FeedAdapter();
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                listScrollState = state;
                lastVisiblePosition = -1;
                if (state != SCROLL_STATE_TOUCH_SCROLL) {
                    scrollDistance = 0;
                    pendingFingerScroll = 0;
                    chromeToggledThisGesture = false;
                }
            }
            @Override public void onScroll(AbsListView view, int first, int count, int total) {
                if (count <= 0) return;
                View firstCard = view.getChildAt(0);
                if (firstCard != null) {
                    int top = firstCard.getTop();
                    int consumed = lastVisibleTop - top;
                    // A chrome relayout can move the list while the finger is stationary.
                    // Count only scrolling in the direction of a fresh touch movement.
                    if (listScrollState == SCROLL_STATE_TOUCH_SCROLL
                            && lastVisiblePosition == first
                            && Integer.signum(consumed) == Integer.signum(pendingFingerScroll)
                            && Math.abs(consumed) <= Math.abs(pendingFingerScroll) + dp(2)
                            && (chromeAnimator == null || !chromeAnimator.isRunning()))
                        onCardScroll(consumed);
                    pendingFingerScroll = 0;
                    lastVisiblePosition = first;
                    lastVisibleTop = top;
                }
                int width = list.getColumnWidth();
                if (width <= 0) width = Math.max(dp(180), getResources().getDisplayMetrics().widthPixels - dp(28));
                for (int i = first + count; i < Math.min(items.size(), first + count + 4); i++)
                    ((TubeApplication) getApplication()).imageLoader().prefetch(
                            items.get(i).source, items.get(i).thumbnail, width, width * 9 / 16);
            }
        });
        list.setOnTouchListener((view, event) -> {
            if (page == Page.SETTINGS) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                scrollDistance = 0;
                pendingFingerScroll = 0;
                lastTouchRawY = event.getRawY();
                chromeToggledThisGesture = false;
                pullStartY = event.getY();
                pullFromTop = list.getFirstVisiblePosition() == 0
                        && (list.getChildCount() == 0 || list.getChildAt(0).getTop()
                        >= list.getPaddingTop());
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                pendingFingerScroll = Math.round(lastTouchRawY - event.getRawY());
                lastTouchRawY = event.getRawY();
                if (pullFromTop && event.getY() - pullStartY > dp(18)) setChromeHidden(false);
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                if (pullFromTop && event.getY() - pullStartY > dp(110)) refresh();
                pullFromTop = false;
                scrollDistance = 0;
                pendingFingerScroll = 0;
                chromeToggledThisGesture = false;
            } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                pullFromTop = false;
                scrollDistance = 0;
                pendingFingerScroll = 0;
                chromeToggledThisGesture = false;
            }
            return false;
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= items.size()) return;
            VideoItem item = items.get(position);
            if (page == Page.CHANNELS && activeChannel == null) showChannel(item);
            else {
                skipResumeReload = true;
                VideoActions.play(this, item, items);
            }
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= items.size()) return false;
            VideoItem item = items.get(position);
            if (tvCatalogOpen()) showTvChannelActions(item);
            else VideoActions.show(this, item, () -> showChannel(item),
                    this::refreshFilmsIfVisible, items);
            return true;
        });
        feed.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = label("", 16, SECONDARY);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(28), dp(18), dp(28), dp(18));
        feed.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        tabletHomeRows = new TvHomeRows(this, new TvHomeRows.Actions() {
            @Override public void play(VideoItem item) {
                skipResumeReload = true;
                VideoActions.play(MobileBrowseActivity.this, item, items);
            }
            @Override public void play(VideoItem item, List<VideoItem> section) {
                skipResumeReload = true;
                VideoActions.play(MobileBrowseActivity.this, item, section);
            }
            @Override public void menu(VideoItem item) {
                VideoActions.show(MobileBrowseActivity.this, item,
                        () -> showChannel(item), MobileBrowseActivity.this::refreshFilmsIfVisible,
                        items);
            }
            @Override public void menu(VideoItem item, List<VideoItem> section) {
                VideoActions.show(MobileBrowseActivity.this, item,
                        () -> showChannel(item), MobileBrowseActivity.this::refreshFilmsIfVisible,
                        section);
            }
            @Override public void navigation() {
                if (tabletRail.getChildCount() > 1) tabletRail.getChildAt(1).requestFocus();
            }
        }, true);
        tabletHomeRows.setScrollMotionListener(dy -> {
            if (page == Page.HOME && isTabletLandscape() && tabletHomeRows.isShown())
                onCardScroll(dy);
        });
        tabletHomeRows.setPullRefreshListener(() -> {
            if (page == Page.HOME && activeChannel == null) refresh();
        }, () -> setChromeHidden(false));
        tabletHomeRows.setBackgroundColor(Color.TRANSPARENT);
        tabletHomeRows.setVisibility(View.GONE);
        feed.addView(tabletHomeRows, new FrameLayout.LayoutParams(-1, -1));
        settingsPanel = new MobileSettingsPanel(this,
                () -> startActivity(new Intent(this, NetworkSettingsActivity.class)), () -> show(page),
                this::exportLibrary, this::importLibrary, this::recreate);
        settingsPanel.setVisibility(View.GONE);
        feed.addView(settingsPanel, new FrameLayout.LayoutParams(-1, -1));
        root.addView(feed, new LinearLayout.LayoutParams(-1, 0, 1));

        navigation = new LinearLayout(this);
        navigation.setBackground(MobileAuroraTheme.stroke(PANEL,
                dp(20), ACCENT, dp(1)));
        navigation.setPadding(dp(4), dp(3), dp(4), dp(3));
        LinearLayout.LayoutParams navParams = size(-1, 66);
        navParams.leftMargin = dp(2);
        navParams.rightMargin = dp(2);
        root.addView(navigation, navParams);
        tabletRail = new LinearLayout(this);
        tabletRail.setOrientation(LinearLayout.VERTICAL);
        tabletRail.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tabletRail.setBackground(MobileAuroraTheme.stroke(PANEL, dp(16), ACCENT, dp(1)));
        FrameLayout shell = new FrameLayout(this);
        shell.setBackgroundColor(BACKGROUND);
        themeImage = new ImageView(this);
        themeImage.setImageResource(TvAppearancePreferences.backgroundImage(this));
        themeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        shell.addView(themeImage, new FrameLayout.LayoutParams(-1, -1));
        if (TvAppearancePreferences.theme(this) != 2) {
            View statusScrim = new View(this);
            statusScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x99071426, Color.TRANSPARENT}));
            shell.addView(statusScrim, new FrameLayout.LayoutParams(
                    -1, dp(48), Gravity.TOP));
        }
        shell.addView(root, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams railParams = new FrameLayout.LayoutParams(
                dp(TabletLayout.RAIL_WIDTH_DP), -1, Gravity.START);
        shell.addView(tabletRail, railParams);
        tabletRail.setVisibility(View.GONE);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            root.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            tabletRail.setPadding(0, safe.top + dp(10), 0, safe.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
        return shell;
    }

    private void show(Page target) {
        if (page == Page.HOME && activeChannel == null && list != null
                && !items.isEmpty() && list.getFirstVisiblePosition() < items.size())
            homeScrollKey = items.get(list.getFirstVisiblePosition()).stableKey();
        if (target == Page.FILMS && page != Page.FILMS) filmGroup = FilmGroup.ALL;
        if (target == Page.LIVE && page != Page.LIVE) liveGroup = LiveGroup.ALL;
        cancelQueuedSearch();
        cancel();
        page = target;
        sortMode = FeedSortPreferences.get(this, page.name());
        activeChannel = null;
        items.clear(); baseItems.clear(); candidates.clear(); subscriptionCandidates.clear();
        history.clear();
        for (WatchHistoryStore.Entry entry : WatchHistoryStore.load(this)) {
            history.add(entry.item);
        }
        if (target == Page.HOME) {
            homeCacheSignature = homeCacheSignature();
            MobileHomeMemoryCache.Snapshot cached = MobileHomeMemoryCache.get(homeCacheSignature);
            homeSkipNetwork = !homeForceNetwork && cached != null
                    && cached.isReady();
            homeForceNetwork = false;
            homeDisplayedItems.clear();
            tabletDisplayedRows.clear();
            if (cached != null) {
                homeDisplayedItems.addAll(cached.visible);
                for (Map.Entry<String, List<VideoItem>> row : cached.rows.entrySet())
                    tabletDisplayedRows.put(row.getKey(), new ArrayList<>(row.getValue()));
                if (homeSkipNetwork) {
                    candidates.addAll(cached.candidates);
                    subscriptionCandidates.addAll(cached.subscriptions);
                }
            }
        }
        actions.removeAllViews();
        syncingSearchText = true;
        landscapeQuery.setText(query.getText());
        syncingSearchText = false;
        searchRow.setVisibility(target == Page.SEARCH ? View.VISIBLE : View.GONE);
        topics.setVisibility(target == Page.HOME || target == Page.SEARCH || target == Page.POPULAR
                ? View.VISIBLE : View.GONE);
        switch (target) {
            case HOME:
                heading.setText("Главная");
                if (!homeSkipNetwork && MobileBrowsePreferences.recommendHistory(this) && !history.isEmpty()) {
                    List<String> queries = RecommendationEngine.queries(history);
                    for (String value : queries) searchAll(value, false);
                }
                if (!homeSkipNetwork && MobileBrowsePreferences.recommendSubscriptions(this)) {
                    for (VideoItem channel : SubscriptionStore.load(this))
                        enqueueSubscription(channel);
                }
                if (!homeSkipNetwork) searchAll("популярное", false);
                break;
            case SEARCH:
                heading.setText("Поиск");
                if (searchQuery.trim().length() >= 2) searchAll(searchQuery.trim(), false);
                break;
            case POPULAR:
                heading.setText("Популярное");
                searchAll("популярное", false);
                break;
            case FILMS:
                heading.setText("Фильмы");
                action(filmGroup == FilmGroup.ALL ? "✓ Все фильмы" : "Все фильмы",
                        () -> selectFilmGroup(FilmGroup.ALL));
                action(filmGroup == FilmGroup.RUTUBE ? "✓ Кино на RUTUBE" : "Кино на RUTUBE",
                        () -> selectFilmGroup(FilmGroup.RUTUBE));
                action(filmGroup == FilmGroup.VK ? "✓ Кино на VK" : "Кино на VK",
                        () -> selectFilmGroup(FilmGroup.VK));
                action(filmGroup == FilmGroup.OK ? "✓ Кино на OK.ru" : "Кино на OK.ru",
                        () -> selectFilmGroup(FilmGroup.OK));
                action("Художественные", () -> findFilms("художественный фильм"));
                action("Документальные", () -> findFilms("документальный фильм"));
                action("Мультфильмы", () -> findFilms("мультфильм полный"));
                rebuildSavedFilms();
                loadFilms();
                break;
            case LIVE:
                heading.setText("В эфире");
                action(liveGroup == LiveGroup.ALL ? "✓ Трансляции" : "Трансляции",
                        () -> selectLiveGroup(LiveGroup.ALL));
                action(liveGroup == LiveGroup.RUTUBE_TV ? "✓ ТВ RUTUBE" : "ТВ RUTUBE",
                        () -> selectLiveGroup(LiveGroup.RUTUBE_TV));
                action(liveGroup == LiveGroup.VK_TV ? "✓ ТВ VK Видео" : "ТВ VK Видео",
                        () -> selectLiveGroup(LiveGroup.VK_TV));
                action(liveGroup == LiveGroup.OK_TV ? "✓ ТВ OK.ru" : "ТВ OK.ru",
                        () -> selectLiveGroup(LiveGroup.OK_TV));
                if (liveGroup == LiveGroup.ALL) {
                    action("Новости", () -> findLive("новости"));
                    action("Спорт", () -> findLive("спорт"));
                    action("Музыка", () -> findLive("музыка"));
                }
                else {
                    action("Найти телеканалы", () -> refreshTvChannels(null));
                    action("Добавить по ссылке", this::addTvChannel);
                    action("Скрытые каналы", this::restoreTvChannels);
                    action("Экспорт", this::exportTvChannels);
                    action("Импорт", this::importTvChannels);
                }
                loadLive();
                break;
            case SUBSCRIPTIONS:
                heading.setText("Подписки");
                action("Каналы", () -> show(Page.CHANNELS));
                List<VideoItem> subscriptions = SubscriptionStore.load(this);
                for (VideoItem channel : subscriptions) enqueue(channel.source, () -> repository.channel(channel));
                break;
            case CHANNELS:
                heading.setText("Ваши каналы");
                baseItems.addAll(SubscriptionStore.load(this));
                break;
            case LIBRARY:
                heading.setText("Вы");
                action("История", () -> show(Page.HISTORY));
                action("Избранное", () -> show(Page.FAVORITES));
                action("Настройки", this::settings);
                baseItems.addAll(history);
                break;
            case HISTORY:
                heading.setText("История");
                baseItems.addAll(history);
                break;
            case FAVORITES:
                heading.setText("Избранное");
                baseItems.addAll(FavoriteStore.load(this));
                baseItems.addAll(TvChannelStore.favorites(this));
                break;
            case SETTINGS:
                heading.setText("Настройки");
                break;
        }
        settingsPanel.setVisibility(target == Page.SETTINGS ? View.VISIBLE : View.GONE);
        list.setVisibility(target == Page.SETTINGS ? View.GONE : View.VISIBLE);
        actionsScroller.setVisibility(actions.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        sortRow.setVisibility(target == Page.CHANNELS || target == Page.HISTORY
                || target == Page.LIBRARY ? View.GONE : View.VISIBLE);
        updateSortLabel();
        applySort();
        updateNavigation();
        render();
        if (!items.isEmpty()) {
            int position = 0;
            if (target == Page.HOME && homeScrollKey != null)
                for (int i = 0; i < items.size(); i++)
                    if (homeScrollKey.equals(items.get(i).stableKey())) { position = i; break; }
            list.setSelection(position);
        }
        if (target == Page.SEARCH && searchQuery.isEmpty()
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
            query.requestFocus();
            query.postDelayed(() -> ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .showSoftInput(query, InputMethodManager.SHOW_IMPLICIT), 120);
        }
        applyLayout();
    }

    private void showChannel(VideoItem channel) {
        cancel();
        activeChannel = channel;
        items.clear(); baseItems.clear(); candidates.clear();
        searchRow.setVisibility(View.GONE);
        topics.setVisibility(View.GONE);
        heading.setText(VideoPresentation.channel(channel));
        actions.removeAllViews();
        actionsScroller.setVisibility(View.VISIBLE);
        sortRow.setVisibility(View.VISIBLE);
        action(SubscriptionStore.contains(this, channel) ? "Отписаться" : "Подписаться", () -> {
            try {
                SubscriptionStore.set(this, channel, !SubscriptionStore.contains(this, channel));
                showChannel(channel);
            } catch (Exception error) { Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }
        });
        enqueue(channel.source, () -> repository.channel(channel));
        applySort();
        render();
        applyLayout();
    }

    private void submitSearch() {
        searchQuery = query.getText().toString().trim();
        if (searchQuery.length() < 2) { query.setError("Введите хотя бы два символа"); return; }
        cancelQueuedSearch();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query.getWindowToken(), 0);
        query.clearFocus();
        landscapeQuery.clearFocus();
        show(Page.SEARCH);
    }

    private void watchQuery(EditText source, EditText other) {
        source.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) {
                if (syncingSearchText) return;
                String typed = value.toString();
                if (!typed.contentEquals(other.getText())) {
                    syncingSearchText = true;
                    other.setText(typed);
                    syncingSearchText = false;
                }
                searchQuery = typed.trim();
                cancelQueuedSearch();
                if (page != Page.SEARCH) {
                    if (source != landscapeQuery || searchQuery.length() < 2) return;
                    queuedSearch = () -> {
                        queuedSearch = null;
                        show(Page.SEARCH);
                    };
                    searchHandler.postDelayed(queuedSearch, 450);
                    return;
                }
                cancel();
                items.clear(); baseItems.clear(); candidates.clear();
                applySort(); render();
                queuedSearch = () -> {
                    queuedSearch = null;
                    if (searchQuery.length() >= 2) searchAll(searchQuery, false);
                };
                searchHandler.postDelayed(queuedSearch, 450);
            }
        });
    }

    private void cancelQueuedSearch() {
        if (queuedSearch == null) return;
        searchHandler.removeCallbacks(queuedSearch);
        queuedSearch = null;
    }

    private void startVoiceSearch() {
        Intent speech = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Что найти?");
        try { startActivityForResult(speech, VOICE_SEARCH_REQUEST); }
        catch (RuntimeException error) {
            Toast.makeText(this, "Голосовой ввод недоступен на устройстве", Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        if (activeChannel != null) showChannel(activeChannel);
        else {
            if (page == Page.HOME) homeForceNetwork = true;
            if (page == Page.FILMS)
                for (String source : new String[]{"RUTUBE", "VK VIDEO", "OK"})
                    TvFilmCatalogCache.invalidate(this, source);
            show(page);
        }
    }

    private String homeCacheSignature() {
        StringBuilder key = new StringBuilder("mobile|").append(sortMode.name())
                .append('|').append(MobileBrowsePreferences.recommendHistory(this))
                .append('|').append(MobileBrowsePreferences.recommendSubscriptions(this));
        for (String source : FeedRepository.SOURCES)
            key.append('|').append(source).append(':')
                    .append(MobileBrowsePreferences.sourceEnabled(this, source));
        for (VideoItem channel : SubscriptionStore.load(this))
            key.append('|').append(channel.stableKey());
        return key.toString();
    }

    private void refreshFilmsIfVisible() {
        if (page == Page.FILMS) show(Page.FILMS);
    }

    private String filmSource() {
        switch (filmGroup) {
            case RUTUBE: return "RUTUBE";
            case VK: return "VK VIDEO";
            case OK: return "OK";
            default: return "";
        }
    }

    private void selectFilmGroup(FilmGroup group) { filmGroup = group; show(Page.FILMS); }
    private void selectLiveGroup(LiveGroup group) { liveGroup = group; show(Page.LIVE); }

    private void findLive(String query) {
        liveGroup = LiveGroup.ALL;
        cancel(); candidates.clear(); subscriptionCandidates.clear(); baseItems.clear();
        applySort(); render();
        searchAll(query, true);
    }

    private void rebuildSavedFilms() {
        String source = filmSource();
        for (VideoItem item : SavedFilmsStore.load(this))
            if (source.isEmpty() || source.equals(item.source)) baseItems.add(item);
    }

    private void loadFilms() {
        if (filmGroup == FilmGroup.ALL || filmGroup == FilmGroup.RUTUBE)
            loadFilmCatalog("RUTUBE", RutubeTvCatalog::movies, true);
        if (filmGroup == FilmGroup.ALL || filmGroup == FilmGroup.VK)
            loadFilmCatalog("VK VIDEO", () -> repository.search("VK VIDEO", "фильмы и сериалы"), false);
        if (filmGroup == FilmGroup.ALL || filmGroup == FilmGroup.OK)
            loadFilmCatalog("OK", OkClient::newFilmsCatalog, true);
    }

    private void loadFilmCatalog(String source, Load operation, boolean trusted) {
        if (!MobileBrowsePreferences.sourceEnabled(this, source)) return;
        TvFilmCatalogCache.Snapshot cached = TvFilmCatalogCache.load(this, source);
        if (cached != null) {
            candidates.addAll(cached.items);
            Set<String> visible = new HashSet<>();
            for (VideoItem item : baseItems) visible.add(item.stableKey());
            for (VideoItem item : cached.items)
                if (visible.add(item.stableKey())) baseItems.add(item);
        }
        if (cached != null && cached.isFresh(System.currentTimeMillis())) return;
        enqueue(source, () -> {
            List<VideoItem> filtered = new ArrayList<>();
            for (VideoItem item : operation.run())
                if (FilmCatalog.includes(item, trusted)) filtered.add(item);
            TvFilmCatalogCache.save(getApplicationContext(), source, filtered);
            return filtered;
        }, false, true);
    }

    private void findFilms(String query) {
        cancel();
        candidates.clear(); subscriptionCandidates.clear(); baseItems.clear();
        rebuildSavedFilms(); applySort(); render();
        String source = filmSource();
        if (!source.isEmpty()) enqueue(source, () -> repository.search(source, query));
        else for (String platform : new String[]{"RUTUBE", "VK VIDEO", "OK"})
            enqueue(platform, () -> repository.search(platform, query));
    }

    private void loadLive() {
        if (tvCatalogOpen()) {
            if (!TvChannelStore.initialDiscoveryDone(this, tvSource())) {
                List<VideoItem> previous = new ArrayList<>(history);
                previous.addAll(FavoriteStore.load(this));
                TvChannelStore.merge(this, previous);
            }
            for (TvChannelStore.Entry entry : TvChannelStore.visible(this, tvSource()))
                baseItems.add(entry.video());
            if (!TvChannelStore.initialDiscoveryDone(this, tvSource())
                    && MobileBrowsePreferences.sourceEnabled(this, tvSource())) {
                TvChannelStore.markInitialDiscovery(this, tvSource());
                refreshTvChannels(null);
            }
            return;
        }
        switch (liveGroup) {
            default:
                if (MobileBrowsePreferences.sourceEnabled(this, "RUTUBE"))
                    enqueue("RUTUBE", RutubeTvCatalog::streams);
                if (MobileBrowsePreferences.sourceEnabled(this, "VK VIDEO"))
                    enqueue("VK VIDEO", VkLiveCatalog::load);
                if (MobileBrowsePreferences.sourceEnabled(this, PeerTubeClient.SOURCE))
                    enqueue(PeerTubeClient.SOURCE,
                            () -> repository.live(PeerTubeClient.SOURCE, ""));
                break;
        }
    }

    private boolean tvCatalogOpen() { return page == Page.LIVE && liveGroup != LiveGroup.ALL; }

    private String tvSource() {
        return liveGroup == LiveGroup.RUTUBE_TV ? "RUTUBE"
                : liveGroup == LiveGroup.VK_TV ? "VK VIDEO" : "OK";
    }

    private void refreshTvChannels(String queryText) {
        if (!tvCatalogOpen() || pending > 0) return;
        String source = tvSource();
        if (!MobileBrowsePreferences.sourceEnabled(this, source)) {
            Toast.makeText(this, "Площадка отключена в настройках поиска", Toast.LENGTH_LONG).show();
            return;
        }
        if (queryText != null && !queryText.trim().isEmpty()) {
            enqueue(source, () -> repository.live(source, queryText.trim()));
        } else {
            if (liveGroup == LiveGroup.RUTUBE_TV) enqueue(source, RutubeTvCatalog::load);
            if (liveGroup == LiveGroup.OK_TV) enqueue(source, OkClient::liveCatalog);
            enqueue(source, () -> repository.live(source, "телеканал прямой эфир"));
            enqueue(source, () -> repository.live(source, "тв онлайн"));
            if (liveGroup == LiveGroup.VK_TV)
                enqueue(source, () -> repository.live(source, "прямой эфир"));
        }
        render();
    }

    private void refreshTvCatalog() { if (tvCatalogOpen()) show(Page.LIVE); }

    private void tvError(Exception error) {
        Toast.makeText(this, "Каталог: " + error.getMessage(), Toast.LENGTH_LONG).show();
    }

    private interface TvTextAction { void run(String value) throws Exception; }

    private void tvTextInput(String title, String initial, TvTextAction action) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    try { action.run(input.getText().toString().trim()); refreshTvCatalog(); }
                    catch (Exception error) { tvError(error); }
                }).setNegativeButton("Отмена", null).show();
    }

    private void addTvChannel() {
        tvTextInput("Добавить телеканал по ссылке", "https://", value -> {
            TvChannelStore.Link link = TvChannelStore.link(value);
            if (link == null || !tvSource().equals(link.source))
                throw new Exception("Нужна постоянная ссылка выбранной площадки");
            TvChannelStore.addLink(this, value);
        });
    }

    private void showTvChannelActions(VideoItem item) {
        TvChannelStore.Entry entry = TvChannelStore.find(this, item);
        if (entry == null) return;
        String[] choices = {"Смотреть", entry.favorite ? "Убрать из избранного" : "В избранное",
                "Переименовать", "Выше", "Ниже", "Скрыть канал", "Заменить ссылку"};
        new AlertDialog.Builder(this).setTitle(entry.title).setItems(choices, (dialog, which) -> {
            try {
                switch (which) {
                    case 0: VideoActions.play(this, item); return;
                    case 1: TvChannelStore.favorite(this, entry, !entry.favorite); break;
                    case 2: tvTextInput("Название телеканала", entry.title,
                            value -> TvChannelStore.rename(this, entry, value)); return;
                    case 3: TvChannelStore.move(this, entry, -1); break;
                    case 4: TvChannelStore.move(this, entry, 1); break;
                    case 5: TvChannelStore.hidden(this, entry, true); break;
                    case 6: tvTextInput("Заменить ссылку", entry.pageUrl,
                            value -> TvChannelStore.replaceLink(this, entry, value)); return;
                }
                refreshTvCatalog();
            } catch (Exception error) { tvError(error); }
        }).show();
    }

    private void restoreTvChannels() {
        List<TvChannelStore.Entry> hidden = TvChannelStore.hiddenEntries(this, tvSource());
        if (hidden.isEmpty()) {
            Toast.makeText(this, "Скрытых телеканалов нет", Toast.LENGTH_SHORT).show(); return;
        }
        String[] labels = new String[hidden.size()];
        for (int i = 0; i < hidden.size(); i++) labels[i] = hidden.get(i).title;
        new AlertDialog.Builder(this).setTitle("Восстановить телеканал")
                .setItems(labels, (dialog, which) -> {
                    TvChannelStore.hidden(this, hidden.get(which), false); refreshTvCatalog();
                }).setNeutralButton("Восстановить все", (dialog, which) -> {
                    TvChannelStore.restoreHidden(this, tvSource()); refreshTvCatalog();
                }).show();
    }

    private void exportTvChannels() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "RussTube-tv-channels.json");
        startActivityForResult(intent, EXPORT_TV_CHANNELS);
    }

    private void importTvChannels() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        startActivityForResult(intent, IMPORT_TV_CHANNELS);
    }

    private void settings() {
        show(Page.SETTINGS);
    }

    private void searchAll(String value, boolean live) {
        String[] sources = live ? new String[]{"RUTUBE", "VK VIDEO", PeerTubeClient.SOURCE}
                : FeedRepository.SOURCES;
        for (String source : sources) enqueue(source,
                () -> live ? repository.live(source, value) : repository.search(source, value));
    }

    private void enqueue(String source, Load operation) {
        enqueue(source, operation, false);
    }

    private void enqueueSubscription(VideoItem channel) {
        enqueue(channel.source, () -> repository.channel(channel), true);
    }

    private void enqueue(String source, Load operation, boolean subscription) {
        enqueue(source, operation, subscription, false);
    }

    private void enqueue(String source, Load operation, boolean subscription,
                         boolean trustedFilmCollection) {
        if (!MobileBrowsePreferences.sourceEnabled(this, source)) return;
        int current = generation;
        boolean filmMode = page == Page.FILMS && activeChannel == null;
        pending++;
        jobs.add(io.submit(() -> {
            long started = android.os.SystemClock.elapsedRealtime();
            List<VideoItem> loaded = new ArrayList<>();
            boolean failure = false;
            try {
                for (VideoItem item : operation.run())
                    if (!filmMode || FilmCatalog.includes(item, trustedFilmCollection)) loaded.add(item);
            }
            catch (Exception error) { failure = true; }
            if (BuildConfig.DEBUG) {
                int thumbnailCount = 0;
                for (VideoItem item : loaded)
                    if (item.thumbnail != null && !item.thumbnail.isEmpty()) thumbnailCount++;
                android.util.Log.i("RussTubeImagePerf", "catalog=" + source
                        + " urlReadyMs=" + (android.os.SystemClock.elapsedRealtime() - started)
                        + " thumbnails=" + thumbnailCount);
            }
            final List<VideoItem> result = loaded;
            final boolean failedRequest = failure;
            runOnUiThread(() -> {
                if (isFinishing() || current != generation) return;
                pending--;
                if (failedRequest && !failed.contains(source)) failed.add(source);
                if (tvCatalogOpen()) TvChannelStore.merge(this, result);
                else candidates.addAll(result);
                if (subscription) subscriptionCandidates.addAll(result);
                searchHandler.removeCallbacks(renderResults);
                searchHandler.postDelayed(renderResults, items.isEmpty() || pending == 0 ? 0 : 80);
            });
        }));
    }

    private void rebuildResults() {
        if (page == Page.HOME && activeChannel == null && pending > 0
                && (isTabletLandscape() ? !tabletDisplayedRows.isEmpty()
                : !homeDisplayedItems.isEmpty())) {
            status.setText("Загрузка…  ·  Видео: " + items.size());
            return;
        }
        baseItems.clear();
        if (tvCatalogOpen()) {
            for (TvChannelStore.Entry entry : TvChannelStore.visible(this, tvSource()))
                baseItems.add(entry.video());
        } else if (page == Page.HOME && activeChannel == null) {
            baseItems.addAll(HomeFeed.combine(subscriptionCandidates, candidates,
                    history, MobileBrowsePreferences.recommendHistory(this)));
        } else {
            Map<String, VideoItem> unique = new LinkedHashMap<>();
            if (page == Page.FILMS && activeChannel == null)
                for (VideoItem saved : SavedFilmsStore.load(this))
                    if (filmGroup == FilmGroup.ALL || filmSource().equals(saved.source))
                        unique.put(saved.stableKey(), saved);
            for (VideoItem item : page == Page.SUBSCRIPTIONS
                    ? SubscriptionFeed.limit(candidates, history) : candidates)
                unique.put(item.stableKey(), item);
            baseItems.addAll(unique.values());
        }
        if (page == Page.POPULAR) Collections.sort(baseItems,
                (a, b) -> Long.compare(b.views, a.views));
        applySort();
        render();
        if (page == Page.HOME && activeChannel == null && !homeSkipNetwork)
            MobileHomeMemoryCache.save(homeCacheSignature, candidates,
                    subscriptionCandidates, homeDisplayedItems, tabletDisplayedRows,
                    pending == 0 ? android.os.SystemClock.elapsedRealtime() : 0);
    }

    private void chooseSort() {
        VideoSort.Mode[] modes = VideoSort.Mode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
        new AlertDialog.Builder(this).setTitle("Порядок видео")
                .setSingleChoiceItems(labels, sortMode.ordinal(), (dialog, choice) -> {
                    sortMode = modes[choice];
                    FeedSortPreferences.set(this, page.name(), sortMode);
                    updateSortLabel();
                    if (page == Page.HOME && activeChannel == null) {
                        homeSkipNetwork = false;
                        homeCacheSignature = homeCacheSignature();
                        homeDisplayedItems.clear();
                        tabletDisplayedRows.clear();
                        rebuildResults();
                    } else { applySort(); render(); }
                    if (!items.isEmpty()) list.setSelection(0);
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show();
    }

    private void updateSortLabel() {
        sortButton.setText("☷  " + sortMode.label + "  ▾");
        if (landscapeSortButton != null) landscapeSortButton.setText(sortMode.label + "  ▾");
    }

    private TextView compactAction(LinearLayout row, String title, Runnable action) {
        TextView button = label(title, 14, primary);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(round(PANEL, 9));
        LinearLayout.LayoutParams params = size(-2, 40);
        params.rightMargin = dp(8);
        row.addView(button, params);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void onCardScroll(int delta) {
        if (delta == 0 || page == Page.SETTINGS) return;
        if (scrollDistance != 0 && Integer.signum(scrollDistance) != Integer.signum(delta))
            scrollDistance = 0;
        scrollDistance = Math.max(-dp(40), Math.min(dp(40), scrollDistance + delta));
        if (scrollDistance >= dp(20)) {
            setChromeHidden(true);
            scrollDistance = 0;
        } else if (scrollDistance <= -dp(20)) {
            setChromeHidden(false);
            scrollDistance = 0;
        }
    }

    private void setChromeHidden(boolean hidden) {
        if (chromeHidden == hidden) return;
        if (listScrollState == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
            if (chromeToggledThisGesture
                    && Math.abs(lastTouchRawY - chromeToggleRawY) < dp(48)) return;
            chromeToggleRawY = lastTouchRawY;
            chromeToggledThisGesture = true;
        }
        chromeHidden = hidden;
        if (chromeAnimator != null) chromeAnimator.cancel();
        float start = chromeHiddenFraction;
        float end = hidden ? 1f : 0f;
        chromeAnimator = ValueAnimator.ofFloat(start, end);
        chromeAnimator.setDuration(Math.max(90, Math.round(240 * Math.abs(end - start))));
        chromeAnimator.setInterpolator(new DecelerateInterpolator());
        chromeAnimator.addUpdateListener(animation ->
                applyChromeFraction((float) animation.getAnimatedValue()));
        chromeAnimator.start();
    }

    private void applyChromeFraction(float fraction) {
        chromeHiddenFraction = fraction;
        LinearLayout.LayoutParams topParams = (LinearLayout.LayoutParams) topChrome.getLayoutParams();
        int topMargin = -Math.round(topChrome.getMeasuredHeight() * fraction);
        if (topParams.topMargin != topMargin) {
            topParams.topMargin = topMargin;
            topChrome.setLayoutParams(topParams);
        }
        LinearLayout.LayoutParams navParams = (LinearLayout.LayoutParams) navigation.getLayoutParams();
        int bottomMargin = -Math.round(navigation.getMeasuredHeight() * fraction);
        if (navParams.bottomMargin != bottomMargin) {
            navParams.bottomMargin = bottomMargin;
            navigation.setLayoutParams(navParams);
        }
        FrameLayout.LayoutParams contentParams = (FrameLayout.LayoutParams) layoutRoot.getLayoutParams();
        int railMargin = isTabletLandscape() ? dp(TabletLayout.RAIL_WIDTH_DP) : 0;
        if (contentParams.leftMargin != railMargin) {
            contentParams.leftMargin = railMargin;
            layoutRoot.setLayoutParams(contentParams);
        }
        if (tabletRail.getTranslationX() != 0f) tabletRail.setTranslationX(0f);
    }

    private void resetChrome() {
        if (chromeAnimator != null) chromeAnimator.cancel();
        chromeHidden = false;
        scrollDistance = 0;
        applyChromeFraction(0f);
    }

    private void applyLayout() {
        resetChrome();
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        boolean tablet = isTablet();
        boolean tabletLandscape = tablet && landscape;
        headerContainer.setVisibility(tabletLandscape || !landscape ? View.VISIBLE : View.GONE);
        headerContainer.getLayoutParams().height = dp(tabletLandscape ? 64 : 106);
        headerContainer.requestLayout();
        heading.setVisibility(tabletLandscape ? View.GONE : View.VISIBLE);
        landscapeControls.setVisibility(landscape && !tablet ? View.VISIBLE : View.GONE);
        searchRow.setVisibility(tabletLandscape || !landscape && page == Page.SEARCH
                ? View.VISIBLE : View.GONE);
        topics.setVisibility((!landscape || tabletLandscape) && activeChannel == null
                && (page == Page.HOME || page == Page.SEARCH || page == Page.POPULAR)
                ? View.VISIBLE : View.GONE);
        actionsScroller.setVisibility(actions.getChildCount() > 0
                && (!landscape || tabletLandscape || page == Page.FILMS || page == Page.LIVE)
                ? View.VISIBLE : View.GONE);
        sortRow.setVisibility((!landscape || tabletLandscape) && page != Page.SETTINGS
                && page != Page.HISTORY && page != Page.LIBRARY
                && (page != Page.CHANNELS || activeChannel != null)
                ? View.VISIBLE : View.GONE);
        status.setVisibility(landscape && !tabletLandscape || page == Page.SETTINGS
                ? View.GONE : View.VISIBLE);
        summaryRow.setVisibility(sortRow.getVisibility() == View.GONE
                && status.getVisibility() == View.GONE ? View.GONE : View.VISIBLE);
        summaryRow.getLayoutParams().height = sortRow.getVisibility() == View.VISIBLE
                ? dp(48) : dp(28);
        summaryRow.requestLayout();
        navigation.setVisibility(landscape ? View.GONE : View.VISIBLE);
        tabletRail.setVisibility(tabletLandscape ? View.VISIBLE : View.GONE);
        ViewCompat.requestApplyInsets(layoutRoot);
        float widthDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        int columns = TabletLayout.columns(Math.round(widthDp), tablet, landscape);
        list.setNumColumns(columns);
        list.setHorizontalSpacing(dp(14));
        FrameLayout.LayoutParams settingsParams = (FrameLayout.LayoutParams) settingsPanel.getLayoutParams();
        settingsParams.width = tablet ? Math.min(dp(600), dp(Math.round(widthDp)
                - (tabletLandscape ? TabletLayout.RAIL_WIDTH_DP : 0))) : -1;
        settingsParams.gravity = Gravity.END;
        settingsPanel.setLayoutParams(settingsParams);
        adapter.notifyDataSetChanged();
        updateTabletHomeRows();
    }

    private boolean isTablet() {
        return TabletLayout.isTablet(getResources().getConfiguration().smallestScreenWidthDp);
    }

    private boolean isTabletLandscape() {
        return isTablet() && getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        int first = list.getFirstVisiblePosition();
        super.onConfigurationChanged(configuration);
        skipResumeReload = true;
        if (!landscapeQuery.hasFocus()) {
            syncingSearchText = true;
            landscapeQuery.setText(query.getText());
            syncingSearchText = false;
        }
        applyLayout();
        if (!items.isEmpty()) list.setSelection(first);
    }

    private void applySort() {
        items.clear();
        if (tvCatalogOpen()) { items.addAll(baseItems); return; }
        Set<String> unavailable = UnavailableVideoStore.keys(this);
        Set<String> watched = new java.util.HashSet<>();
        if (page == Page.SUBSCRIPTIONS || page == Page.POPULAR)
            for (VideoItem entry : history) watched.add(entry.stableKey());
        for (VideoItem item : baseItems)
            if ((page == Page.HISTORY || page == Page.FAVORITES
                    || (page == Page.CHANNELS && activeChannel == null)
                    || VideoVisibility.showInDiscovery(item))
                    && (activeChannel != null || page == Page.SEARCH || page == Page.HISTORY
                    || page == Page.FAVORITES || page == Page.CHANNELS || page == Page.SUBSCRIPTIONS
                    || !NotRecommendedChannels.contains(this, item))
                    && !watched.contains(item.stableKey())
                    && (page != Page.HOME
                    || !unavailable.contains(item.stableKey()))) items.add(item);
        if (page != Page.HISTORY && (page != Page.CHANNELS || activeChannel != null))
            VideoSort.apply(items, sortMode);
        if (page == Page.HOME && activeChannel == null) {
            Set<String> hidden = new HashSet<>(unavailable);
            for (VideoItem watchedItem : history) hidden.add(watchedItem.stableKey());
            for (VideoItem shown : homeDisplayedItems)
                if (NotRecommendedChannels.contains(this, shown)) hidden.add(shown.stableKey());
            List<VideoItem> merged = TvHomeFeed.mergeNew(
                    Collections.singletonMap("mobile", homeDisplayedItems),
                    Collections.singletonMap("mobile", homeSkipNetwork
                            ? Collections.emptyList() : new ArrayList<>(items)), hidden,
                    Collections.singletonList("mobile"), 60).get("mobile");
            items.clear();
            items.addAll(merged);
            homeDisplayedItems.clear();
            homeDisplayedItems.addAll(merged);
        }
    }

    void refreshAfterVideoAction() {
        history.clear();
        for (WatchHistoryStore.Entry entry : WatchHistoryStore.load(this)) history.add(entry.item);
        for (Map.Entry<String, List<VideoItem>> row : tabletDisplayedRows.entrySet()) {
            List<VideoItem> videos = row.getValue();
            for (int i = videos.size() - 1; i >= 0; i--) {
                VideoItem item = videos.get(i);
                if (WatchHistoryStore.contains(this, item)
                        || !TvHomeFeed.RECENT.equals(row.getKey())
                        && NotRecommendedChannels.contains(this, item)) videos.remove(i);
            }
        }
        if (page == Page.HOME && activeChannel == null) rebuildResults();
        else { applySort(); render(); }
    }

    private void render() {
        adapter.notifyDataSetChanged();
        status.setText((pending > 0 ? "Загрузка…  ·  " : "") + "Видео: " + items.size()
                + (failed.isEmpty() ? "" : "  ·  Недоступны: " + TextUtils.join(", ", failed)));
        empty.setText(pending > 0 ? "Ищем видео…"
                : activeChannel != null
                        && !MobileBrowsePreferences.sourceEnabled(this, activeChannel.source)
                        ? "Эта площадка выключена в настройках"
                : page == Page.SEARCH && searchQuery.length() < 2 ? "Введите хотя бы два символа"
                : page == Page.SUBSCRIPTIONS ? "Подпишитесь на канал через меню видео"
                : page == Page.LIVE ? "Сейчас нет подтверждённых эфиров"
                : page == Page.FILMS ? "Фильмы пока не найдены"
                : page == Page.FAVORITES ? "Сохранённые видео появятся здесь"
                : page == Page.LIBRARY || page == Page.HISTORY ? "История просмотра пока пуста"
                : page == Page.CHANNELS && activeChannel == null ? "Подписок пока нет"
                : "Видео пока не найдены");
        updateTabletHomeRows();
    }

    private void updateTabletHomeRows() {
        if (tabletHomeRows == null) return;
        boolean showRows = isTabletLandscape() && page == Page.HOME && activeChannel == null;
        tabletHomeRows.setVisibility(showRows ? View.VISIBLE : View.GONE);
        list.setVisibility(showRows || page == Page.SETTINGS ? View.GONE : View.VISIBLE);
        if (!showRows) {
            empty.setVisibility(page != Page.SETTINGS && items.isEmpty()
                    ? View.VISIBLE : View.GONE);
            return;
        }
        Set<String> enabled = new HashSet<>();
        for (String source : FeedRepository.SOURCES)
            if (MobileBrowsePreferences.sourceEnabled(this, source)) enabled.add(source);
        Set<String> hidden = new HashSet<>(UnavailableVideoStore.keys(this));
        for (VideoItem item : history) hidden.add(item.stableKey());
        for (List<VideoItem> row : tabletDisplayedRows.values()) for (VideoItem item : row)
            if (NotRecommendedChannels.contains(this, item)) hidden.add(item.stableKey());
        if (homeSkipNetwork) {
            Map<String, List<VideoItem>> visible = TvHomeFeed.freezeVisible(
                    tabletDisplayedRows, Collections.emptyMap(), hidden, TvHomeFeed.ORDER);
            tabletDisplayedRows.clear();
            tabletDisplayedRows.putAll(visible);
            tabletHomeRows.setRows(visible, Collections.emptySet(), Collections.emptySet());
            empty.setVisibility(tabletHomeRows.hasVideos() ? View.GONE : View.VISIBLE);
            return;
        }
        Map<String, List<VideoItem>> latest = TvHomeFeed.build(subscriptionCandidates,
                NotRecommendedChannels.filter(this, candidates), history, UnavailableVideoStore.keys(this), enabled, 30,
                MobileBrowsePreferences.recommendHistory(this));
        List<VideoItem> recommended = latest.get(TvHomeFeed.RECOMMENDED);
        for (int i = recommended.size() - 1; i >= 0; i--)
            if (NotRecommendedChannels.contains(this, recommended.get(i))) recommended.remove(i);
        Map<String, List<VideoItem>> visible = TvHomeFeed.mergeNew(
                tabletDisplayedRows, latest, hidden, TvHomeFeed.ORDER, 30);
        tabletDisplayedRows.clear();
        tabletDisplayedRows.putAll(visible);
        tabletHomeRows.setRows(visible, Collections.emptySet(), Collections.emptySet());
        empty.setVisibility(tabletHomeRows.hasVideos() ? View.GONE : View.VISIBLE);
    }

    private void updateNavigation() {
        navigation.removeAllViews();
        tabletRail.removeAllViews();
        ImageView railBrand = new ImageView(this);
        railBrand.setImageResource(R.mipmap.ic_launcher);
        railBrand.setScaleType(ImageView.ScaleType.FIT_CENTER);
        railBrand.setContentDescription("RussTube");
        tabletRail.addView(railBrand, size(-1, 56));
        Page selected = page == Page.SEARCH || page == Page.POPULAR ? Page.HOME
                : page == Page.HISTORY || page == Page.FAVORITES || page == Page.CHANNELS
                        || page == Page.SETTINGS ? Page.LIBRARY : page;
        for (int i = 0; i < TABS.length; i++) {
            Page target = TABS[i];
            boolean active = selected == target;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            ImageView image = new ImageView(this);
            image.setImageDrawable(TvIcons.icon(TAB_ICONS[i], active ? ACCENT : SECONDARY, dp(25)));
            tab.addView(image, size(27, 27));
            TextView name = label(TAB_LABELS[i], MobileAuroraTheme.NAV_LABEL_SP,
                    active ? ACCENT : SECONDARY);
            name.setGravity(Gravity.CENTER);
            tab.addView(name, size(-1, 22));
            navigation.addView(tab, new LinearLayout.LayoutParams(0, -1, 1));
            tab.setOnClickListener(v -> {
                if (page != target || activeChannel != null) show(target);
            });
            LinearLayout railTab = new LinearLayout(this);
            railTab.setOrientation(LinearLayout.VERTICAL);
            railTab.setGravity(Gravity.CENTER);
            railTab.setContentDescription(TAB_LABELS[i]);
            railTab.setBackground(active ? MobileAuroraTheme.stroke(TvAppearancePreferences.focus(this),
                    dp(12), ACCENT, dp(2)) : round(PANEL, 12));
            ImageView railIcon = new ImageView(this);
            railIcon.setImageDrawable(TvIcons.icon(TAB_ICONS[i],
                    active ? ACCENT : SECONDARY, dp(25)));
            railTab.addView(railIcon, size(27, 27));
            TextView railName = label(TAB_LABELS[i], 10, active ? ACCENT : SECONDARY);
            railName.setGravity(Gravity.CENTER);
            railTab.addView(railName, size(-1, 20));
            LinearLayout.LayoutParams railItemParams = size(-1, 68);
            railItemParams.leftMargin = dp(5);
            railItemParams.rightMargin = dp(5);
            railItemParams.bottomMargin = dp(4);
            tabletRail.addView(railTab, railItemParams);
            railTab.setOnClickListener(v -> {
                if (page != target || activeChannel != null) show(target);
            });
        }
    }

    private void action(String title, Runnable callback) {
        TextView button = label(title, 13, primary);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setBackground(round(PANEL, 9));
        LinearLayout.LayoutParams params = size(-2, 38);
        params.rightMargin = dp(8);
        actions.addView(button, params);
        button.setOnClickListener(v -> callback.run());
    }

    private TextView icon(String type, String description, Runnable callback) {
        TextView button = label("", 20, primary);
        button.setGravity(Gravity.CENTER);
        button.setCompoundDrawables(null, TvIcons.icon(type, primary, dp(23)), null, null);
        button.setContentDescription(description);
        button.setOnClickListener(v -> callback.run());
        return button;
    }

    private TextView label(String text, int sp, int color) {
        TextView result = new TextView(this);
        result.setText(text); result.setTextSize(sp); result.setTextColor(color);
        result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }

    private GradientDrawable round(int color, int radius) {
        return MobileAuroraTheme.round(color, dp(radius));
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width),
                height < 0 ? height : dp(height));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void cancel() {
        generation++;
        searchHandler.removeCallbacks(renderResults);
        for (Future<?> job : jobs) job.cancel(true);
        jobs.clear(); io.purge(); pending = 0; failed.clear();
    }

    @Override protected void onResume() {
        super.onResume();
        updates.onResume();
        if (firstResume) { firstResume = false; return; }
        if (skipResumeReload) {
            skipResumeReload = false;
            if (page == Page.HOME && activeChannel == null) {
                history.clear();
                for (WatchHistoryStore.Entry entry : WatchHistoryStore.load(this))
                    history.add(entry.item);
                rebuildResults();
            } else if (tvCatalogOpen()) rebuildResults(); else render();
            return;
        }
        if (activeChannel != null) showChannel(activeChannel);
        else if (page == Page.HOME || page == Page.HISTORY || page == Page.LIBRARY
                || page == Page.POPULAR
                || page == Page.FAVORITES || page == Page.SUBSCRIPTIONS || page == Page.CHANNELS) show(page);
        else if (tvCatalogOpen()) { rebuildResults(); }
        else render();
    }

    @Override protected void onPause() {
        updates.onPause();
        super.onPause();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == EXPORT_LIBRARY_REQUEST || requestCode == IMPORT_LIBRARY_REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                if (requestCode == EXPORT_LIBRARY_REQUEST) writeLibrary(data.getData());
                else readLibrary(data.getData());
            }
            return;
        }
        if (requestCode == EXPORT_TV_CHANNELS || requestCode == IMPORT_TV_CHANNELS) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                io.execute(() -> {
                    try {
                        if (requestCode == EXPORT_TV_CHANNELS) {
                            try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                                if (output == null) throw new Exception("Файл недоступен");
                                output.write(TvChannelStore.exportJson(this).getBytes(
                                        java.nio.charset.StandardCharsets.UTF_8));
                            }
                        } else {
                            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                            try (InputStream input = getContentResolver().openInputStream(uri)) {
                                if (input == null) throw new Exception("Файл недоступен");
                                byte[] buffer = new byte[8192]; int count;
                                while ((count = input.read(buffer)) != -1) {
                                    if (bytes.size() + count > 2 * 1024 * 1024)
                                        throw new Exception("Файл каталога слишком большой");
                                    bytes.write(buffer, 0, count);
                                }
                            }
                            TvChannelStore.importJson(this, new String(bytes.toByteArray(),
                                    java.nio.charset.StandardCharsets.UTF_8));
                        }
                        runOnUiThread(() -> {
                            refreshTvCatalog();
                            Toast.makeText(this, "Каталог телеканалов обновлён", Toast.LENGTH_LONG).show();
                        });
                    } catch (Exception error) { runOnUiThread(() -> tvError(error)); }
                });
            }
            return;
        }
        if (requestCode == VOICE_SEARCH_REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> results = data.getStringArrayListExtra(
                        RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()) {
                    query.setText(results.get(0));
                    submitSearch();
                }
            }
            return;
        }
        updates.onActivityResult(requestCode);
    }

    private void exportLibrary() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "RussTube-library.json");
        startActivityForResult(intent, EXPORT_LIBRARY_REQUEST);
    }

    private void importLibrary() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        startActivityForResult(intent, IMPORT_LIBRARY_REQUEST);
    }

    private void writeLibrary(Uri uri) {
        io.execute(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new Exception("Файл недоступен для записи");
                MobileLibraryTransfer.write(this, output);
                runOnUiThread(() -> Toast.makeText(this, "Подписки и Избранное сохранены",
                        Toast.LENGTH_LONG).show());
            } catch (Exception error) { libraryError(error); }
        });
    }

    private void readLibrary(Uri uri) {
        io.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new Exception("Файл недоступен для чтения");
                MobileLibraryTransfer.ImportData backup = MobileLibraryTransfer.read(input);
                runOnUiThread(() -> new AlertDialog.Builder(this)
                        .setTitle("Загрузить библиотеку?")
                        .setMessage("В файле " + backup.channels.size() + " "
                                + plural(backup.channels.size(), "канал", "канала", "каналов")
                                + " и " + backup.favorites.size()
                                + " избранных видео. Существующие записи сохранятся.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Загрузить", (dialog, which) -> io.execute(() -> {
                            try {
                                MobileLibraryTransfer.Result added = MobileLibraryTransfer.merge(this, backup);
                                runOnUiThread(() -> Toast.makeText(this,
                                        "Добавлено: " + added.channels + " "
                                                + plural(added.channels, "канал", "канала", "каналов")
                                                + ", " + added.favorites + " видео", Toast.LENGTH_LONG).show());
                            } catch (Exception error) { libraryError(error); }
                        })).show());
            } catch (Exception error) { libraryError(error); }
        });
    }

    private void libraryError(Exception error) {
        runOnUiThread(() -> Toast.makeText(this, "Библиотека: " + error.getMessage(),
                Toast.LENGTH_LONG).show());
    }

    private static String plural(int count, String one, String few, String many) {
        int remainder = count % 100;
        if (remainder >= 11 && remainder <= 14) return many;
        switch (count % 10) {
            case 1: return one;
            case 2: case 3: case 4: return few;
            default: return many;
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("page", page.name()); state.putString("query", searchQuery);
        state.putString("film_group", filmGroup.name()); state.putString("live_group", liveGroup.name());
        super.onSaveInstanceState(state);
    }

    @Override public void onBackPressed() {
        if (activeChannel != null) { show(page); return; }
        if (page == Page.HISTORY || page == Page.FAVORITES || page == Page.CHANNELS
                || page == Page.SETTINGS) {
            show(Page.LIBRARY); return;
        }
        if (page != Page.HOME) { show(Page.HOME); return; }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        cancelQueuedSearch(); updates.onDestroy(); cancel(); io.shutdownNow(); super.onDestroy();
    }

    private interface Load { List<VideoItem> run() throws Exception; }

    private final class FeedAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public VideoItem getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) {
            return position >= 0 && position < items.size()
                    ? items.get(position).stableKey().hashCode() : -1;
        }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Card card;
            if (recycled == null) {
                LinearLayout layout = new LinearLayout(MobileBrowseActivity.this);
                layout.setOrientation(LinearLayout.VERTICAL);
                layout.setBackground(round(PANEL,
                        MobileAuroraTheme.CARD_RADIUS_DP));
                FrameLayout artwork = new FrameLayout(MobileBrowseActivity.this) {
                    @Override protected void onMeasure(int widthSpec, int heightSpec) {
                        int width = View.MeasureSpec.getSize(widthSpec);
                        int artworkHeight = Math.round(width * 9f / 16f);
                        super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(
                                artworkHeight, View.MeasureSpec.EXACTLY));
                    }
                };
                artwork.setBackground(MobileAuroraTheme.stroke(PANEL,
                        dp(MobileAuroraTheme.ARTWORK_RADIUS_DP),
                        ACCENT, dp(1)));
                artwork.setClipToOutline(true);
                ImageView image = new ImageView(MobileBrowseActivity.this);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                artwork.addView(image, new FrameLayout.LayoutParams(-1, -1));
                ImageView source = new ImageView(MobileBrowseActivity.this);
                source.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout.LayoutParams sourceParams = new FrameLayout.LayoutParams(
                        dp(30), dp(30), Gravity.TOP | Gravity.START);
                sourceParams.setMargins(dp(10), dp(10), 0, 0); artwork.addView(source, sourceParams);
                TextView duration = label("", 11, Color.WHITE);
                duration.setTypeface(Typeface.DEFAULT_BOLD);
                duration.setPadding(dp(6), 0, dp(6), 0); duration.setBackground(round(0xee071426, 6));
                FrameLayout.LayoutParams durationParams = new FrameLayout.LayoutParams(-2, dp(22), Gravity.BOTTOM | Gravity.END);
                durationParams.setMargins(0, 0, dp(10), dp(10)); artwork.addView(duration, durationParams);
                ProgressBar progress = new ProgressBar(MobileBrowseActivity.this, null,
                        android.R.attr.progressBarStyleHorizontal);
                progress.setMax(1000);
                progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
                progress.setProgressBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
                artwork.addView(progress, new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM));
                layout.addView(artwork, size(-1, -2));

                LinearLayout info = new LinearLayout(MobileBrowseActivity.this);
                info.setPadding(dp(4), dp(10), dp(2), dp(12));
                TextView avatar = label("", 17, Color.WHITE);
                avatar.setTypeface(Typeface.DEFAULT_BOLD); avatar.setGravity(Gravity.CENTER);
                avatar.setBackground(round(0xff315679, 22));
                info.addView(avatar, size(40, 40));
                LinearLayout text = new LinearLayout(MobileBrowseActivity.this);
                text.setOrientation(LinearLayout.VERTICAL);
                text.setPadding(dp(10), 0, dp(4), 0);
                TextView title = label("", MobileAuroraTheme.CARD_TITLE_SP, primary);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(title, size(-1, -2));
                TextView channel = label("", MobileAuroraTheme.CARD_META_SP, SECONDARY);
                channel.setSingleLine(true); channel.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(channel, size(-1, -2));
                TextView meta = label("", MobileAuroraTheme.CARD_META_SP, SECONDARY);
                meta.setSingleLine(true); meta.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(meta, size(-1, -2));
                info.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                TextView more = label("⋮", 24, primary);
                more.setGravity(Gravity.CENTER);
                more.setContentDescription("Действия с видео");
                info.addView(more, size(38, 42));
                layout.addView(info, size(-1, -2));
                layout.setTag(card = new Card(artwork, info, image, source, duration,
                        progress, avatar, title, channel, meta, more));
                recycled = layout;
            } else card = (Card) recycled.getTag();
            VideoItem item = getItem(position);
            card.artwork.setTag(item.stableKey());
            card.source.setImageResource(SourceIcon.drawable(item));
            card.source.setContentDescription(item.source);
            card.duration.setText(item.isLive ? "В ЭФИРЕ" : VideoPresentation.duration(item.durationMs));
            card.duration.setVisibility(item.isLive || item.durationMs > 0 ? View.VISIBLE : View.GONE);
            card.title.setText(page == Page.CHANNELS && activeChannel == null
                    ? VideoPresentation.channel(item) : item.title);
            String channel = VideoPresentation.channel(item);
            card.avatar.setText(channel.isEmpty() ? "?"
                    : channel.substring(0, 1).toUpperCase(Locale.getDefault()));
            card.avatar.setBackground(round(item.source.contains("VK") ? 0xff315d98
                    : item.source.contains("RUTUBE") ? 0xff4f3990 : 0xff246b76, 22));
            card.channel.setText(item.source + " · " + channel);
            List<String> details = new ArrayList<>();
            if (tvCatalogOpen()) {
                TvChannelStore.Entry channelEntry = TvChannelStore.find(MobileBrowseActivity.this, item);
                if (channelEntry != null) {
                    if (channelEntry.favorite) details.add("★");
                    details.add(channelEntry.status.label);
                }
            } else {
                if (!VideoPresentation.views(item).isEmpty()) details.add(VideoPresentation.views(item));
                if (!VideoPresentation.published(item).isEmpty()) details.add(VideoPresentation.published(item));
            }
            card.meta.setText(TextUtils.join(" · ", details));
            WatchProgressStore.Progress watched = WatchProgressStore.get(MobileBrowseActivity.this, item);
            long total = watched.durationMs > 0 ? watched.durationMs : item.durationMs;
            card.progress.setVisibility(watched.positionMs > 0 && total > 0 ? View.VISIBLE : View.GONE);
            if (total > 0) card.progress.setProgress((int) Math.min(1000, watched.positionMs * 1000 / total));
            card.more.setOnClickListener(v -> {
                if (tvCatalogOpen()) showTvChannelActions(item);
                else VideoActions.show(MobileBrowseActivity.this, item,
                        () -> showChannel(item), MobileBrowseActivity.this::refreshFilmsIfVisible);
            });
            int thumbnailWidth = list.getColumnWidth();
            if (thumbnailWidth <= 0) thumbnailWidth = Math.max(dp(180),
                    getResources().getDisplayMetrics().widthPixels - dp(28));
            ((TubeApplication) getApplication()).imageLoader().load(item.source, item.thumbnail, card.image,
                    thumbnailWidth, thumbnailWidth * 9 / 16);
            return recycled;
        }
    }

    private static final class Card {
        final FrameLayout artwork;
        final LinearLayout info;
        final ImageView image;
        final TextView duration, avatar, title, channel, meta, more;
        final ImageView source;
        final ProgressBar progress;
        Card(FrameLayout artwork, LinearLayout info, ImageView image, ImageView source,
             TextView duration, ProgressBar progress, TextView avatar, TextView title, TextView channel, TextView meta, TextView more) {
            this.artwork = artwork; this.info = info;
            this.image = image; this.source = source; this.duration = duration;
            this.progress = progress; this.avatar = avatar; this.title = title;
            this.channel = channel; this.meta = meta; this.more = more;
        }
    }
}

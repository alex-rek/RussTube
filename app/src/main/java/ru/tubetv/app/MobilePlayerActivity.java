package ru.tubetv.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.TextUtils;
import android.text.Html;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Portrait watch page sharing RussTube's resolver, decoder and local libraries. */
public final class MobilePlayerActivity extends Activity {
    private static final int CREATE_VIDEO_DOCUMENT = 501;
    private static final int END_REPEAT = 0;
    private static final int END_STAY = 1;
    private static final int END_NEXT = 2;
    private static final int END_CLOSE = 3;
    private static final String[] END_ACTIONS = {
            "Повторить видео", "Остаться в окне", "Воспроизвести следующее",
            "Закрыть и вернуться к видеокарточкам"};
    private int BACKGROUND;
    private int SECONDARY;
    private int ACCENT;
    private int surfaceColor;
    private int primary;
    private final ExecutorService resolver = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable hideControls = () -> this.controls.setVisibility(View.GONE);
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateProgress();
            if (started) ui.postDelayed(this, 1000);
        }
    };
    private ExoPlayer player;
    private HeadsetMediaControls headsetControls;
    private LinearLayout root;
    private LinearLayout mediaBody;
    private LinearLayout playerTop;
    private ScrollView relatedScroll;
    private LinearLayout portraitRelated;
    private TextView pageFullscreenButton;
    private LinearLayout toolbar;
    private LinearLayout detailActions;
    private LinearLayout channelRow;
    private ScrollView detailsScroll;
    private MirrorVideoView surface;
    private FrameLayout videoFrame;
    private LinearLayout controls;
    private ProgressBar loading;
    private TextView errorText;
    private TextView playButton;
    private TextView fullscreenButton;
    private TextView endActionButton;
    private TextView captionsButton;
    private TextView captionText;
    private TextView aspectButton;
    private TextView time;
    private TextView favoriteButton;
    private TextView commentsButton;
    private TextView subscribeButton;
    private SeekBar timeline;
    private VideoItem video;
    private final List<VideoItem> relatedVideos = new ArrayList<>();
    private String streamUrl;
    private String pendingDownloadUrl;
    private String streamMimeType;
    private List<MediaItem.SubtitleConfiguration> streamSubtitles = java.util.Collections.emptyList();
    private boolean started;
    private boolean focused = true;
    private boolean failed;
    private boolean playbackReachedReady;
    private boolean vodRefreshAttempted;
    private int liveRetries;
    private boolean tvChannelSuccessRecorded;
    private boolean captionsDisabled = true;
    private boolean scrubbing;
    private boolean recorded;
    private boolean backgroundStarted;
    private boolean pipMode;
    private boolean screenReceiverRegistered;
    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) handoffToBackgroundAudio();
        }
    };
    private boolean autoResume = true;
    private boolean portraitFullscreen;
    private boolean landscapeFullscreen = true;
    private int aspectMode;
    private int videoWidth;
    private int videoHeight;
    private float pixelRatio = 1f;
    private long resumePosition;
    private long knownDuration;
    private long lastSaved;
    private int endAction;

    @Override protected void onCreate(Bundle state) {
        if (TvAppearancePreferences.theme(this) == 2) setTheme(R.style.AppThemeLight);
        super.onCreate(state);
        BACKGROUND = TvAppearancePreferences.background(this);
        SECONDARY = TvAppearancePreferences.secondary(this);
        ACCENT = TvAppearancePreferences.accent(this);
        surfaceColor = TvAppearancePreferences.surface(this);
        primary = TvAppearancePreferences.text(this);
        landscapeFullscreen = !isTabletLandscape();
        endAction = StateStore.mobileEndAction(this);
        if (state != null) {
            portraitFullscreen = state.getBoolean("portrait_fullscreen", false);
            landscapeFullscreen = state.getBoolean("landscape_fullscreen", landscapeFullscreen);
            aspectMode = state.getInt("aspect_mode", 0);
        }
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        Intent intent = getIntent();
        knownDuration = Math.max(0, intent.getLongExtra("duration_ms", 0));
        resumePosition = Math.max(0, intent.getLongExtra("resume_position", 0));
        video = new VideoItem(intent.getStringExtra("source"), intent.getStringExtra("title"),
                intent.getStringExtra("subtitle"), intent.getStringExtra("thumbnail"),
                intent.getStringExtra("resolver_url"), intent.getStringExtra("page_url"), knownDuration)
                .withQuality(intent.getIntExtra("max_width", 0), intent.getIntExtra("max_height", 0))
                .withChannel(intent.getStringExtra("channel_id"), intent.getStringExtra("channel_name"),
                        intent.getStringExtra("channel_url"), intent.getBooleanExtra("live", false))
                .withMetrics(intent.getLongExtra("views", -1), intent.getLongExtra("published_at", 0));
        try {
            JSONArray related = new JSONArray(intent.getStringExtra("related_items"));
            for (int i = 0; i < Math.min(20, related.length()); i++) {
                VideoItem candidate = VideoJson.decode(related.getJSONObject(i));
                if (!candidate.stableKey().equals(video.stableKey())) relatedVideos.add(candidate);
            }
        } catch (Exception ignored) { }
        if (intent.getBooleanExtra("resume_background_audio", false)) {
            autoResume = AudioPlaybackService.shouldAutoResume();
            resumePosition = AudioPlaybackService.takePosition(this, video, resumePosition);
        } else {
            AudioPlaybackService.stopPlayback(this);
        }
        recorded = WatchHistoryStore.contains(this, video);
        setContentView(createContent());
        registerReceiver(screenOffReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        screenReceiverRegistered = true;
        headsetControls = new HeadsetMediaControls(this, () -> {
            if (player != null) player.play();
        }, () -> {
            if (player != null) player.pause();
        }, this::togglePlayback);
        applyOrientation();
        requestNotificationPermission();
        resolveStream();
    }

    private View createContent() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            boolean fullscreen = pipMode || isFullscreen();
            root.setPadding(0, fullscreen ? 0 : safe.top, 0, fullscreen ? 0 : safe.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);

        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = label("‹", 36, primary);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Назад");
        back.setOnClickListener(v -> finish());
        toolbar.addView(back, size(52, 52));
        ImageView brand = new ImageView(this);
        brand.setImageResource(R.drawable.mobile_wordmark);
        brand.setScaleType(ImageView.ScaleType.FIT_START);
        brand.setContentDescription("RussTube");
        toolbar.addView(brand, new LinearLayout.LayoutParams(0, dp(52), 1));
        TextView official = label("↗", 25, primary);
        official.setGravity(Gravity.CENTER);
        official.setContentDescription("Открыть на платформе");
        official.setOnClickListener(v -> openOfficial());
        toolbar.addView(official, size(48, 52));
        TextView window = label("▣", 26, primary);
        window.setGravity(Gravity.CENTER);
        window.setContentDescription("Оконный режим");
        window.setOnClickListener(v -> enterWindowMode());
        toolbar.addView(window, size(48, 52));
        root.addView(toolbar, size(-1, 52));

        videoFrame = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (pipMode || isFullscreen() || isTabletLandscape()) {
                    super.onMeasure(widthSpec, heightSpec);
                    return;
                }
                int width = View.MeasureSpec.getSize(widthSpec);
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(
                        Math.round(width * 9f / 16f), View.MeasureSpec.EXACTLY));
            }
        };
        videoFrame.setBackgroundColor(Color.BLACK);
        videoFrame.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> fitSurface());
        surface = new MirrorVideoView(this);
        surface.setSurfaceListener(new MirrorVideoView.SurfaceListener() {
            @Override public void onSurfaceAvailable(Surface output) {
                if (player != null) player.setVideoSurface(output);
            }
            @Override public void onSurfaceDestroyed(Surface output) {
                if (player != null) player.clearVideoSurface(output);
            }
        });
        videoFrame.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        View tapLayer = new View(this);
        tapLayer.setContentDescription("Показать или скрыть управление видео");
        tapLayer.setOnClickListener(v -> toggleControlsVisibility());
        videoFrame.addView(tapLayer, new FrameLayout.LayoutParams(-1, -1));
        captionText = label("", CaptionPreferences.SIZE_SP[CaptionPreferences.size(this)],
                CaptionPreferences.COLOR_VALUES[CaptionPreferences.color(this)]);
        captionText.setGravity(Gravity.CENTER);
        captionText.setShadowLayer(dp(3), dp(1), dp(1), Color.BLACK);
        captionText.setVisibility(View.GONE);
        FrameLayout.LayoutParams captionParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        captionParams.setMargins(dp(18), 0, dp(18), dp(82));
        videoFrame.addView(captionText, captionParams);
        loading = new ProgressBar(this);
        loading.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        videoFrame.addView(loading, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER));
        errorText = label("Получаю видеопоток…", 14, Color.WHITE);
        errorText.setGravity(Gravity.CENTER);
        errorText.setPadding(dp(24), dp(12), dp(24), dp(12));
        videoFrame.addView(errorText, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(9), dp(12), dp(9), dp(3));
        controls.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, 0xdd000000, 0xf9000000}));
        LinearLayout controlRow = new LinearLayout(this);
        controlRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView rewind = addControl(controlRow, "◀◀", () -> seek(-10_000));
        rewind.setTextSize(22);
        rewind.setContentDescription("Назад на 10 секунд");
        playButton = addControl(controlRow, "▶", this::togglePlayback);
        TextView forward = addControl(controlRow, "▶▶", () -> seek(10_000));
        forward.setTextSize(22);
        forward.setContentDescription("Вперёд на 10 секунд");
        controlRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        time = label("0:00 / 0:00", 12, Color.WHITE);
        time.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        controlRow.addView(time, new LinearLayout.LayoutParams(0, dp(42), 1));
        captionsButton = addControl(controlRow, "CC", this::toggleCaptions);
        captionsButton.setContentDescription("Включить субтитры");
        captionsButton.setVisibility(View.GONE);
        captionsButton.setTextSize(16);
        aspectButton = addControl(controlRow, "Авто", this::cycleAspect);
        aspectButton.setTextSize(12);
        updateAspectButton();
        endActionButton = addControl(controlRow, "⋯", this::chooseEndAction);
        endActionButton.setTextSize(23);
        updateEndActionButton();
        endActionButton.setVisibility(video.isLive ? View.GONE : View.VISIBLE);
        fullscreenButton = addControl(controlRow, "⛶", this::toggleFullscreen);
        fullscreenButton.setTextSize(26);
        fullscreenButton.setContentDescription("На весь экран");
        controls.addView(controlRow, size(-1, 46));
        timeline = new SeekBar(this);
        timeline.setMax(1000);
        timeline.setProgressTintList(ColorStateList.valueOf(ACCENT));
        timeline.setThumbTintList(ColorStateList.valueOf(ACCENT));
        timeline.setProgressBackgroundTintList(ColorStateList.valueOf(0xff888888));
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && player != null && validDuration()) {
                    time.setText(format(player.getDuration() * progress / 1000L)
                            + " / " + format(player.getDuration()));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                scrubbing = true; ui.removeCallbacks(hideControls);
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (player != null && validDuration())
                    player.seekTo(player.getDuration() * bar.getProgress() / 1000L);
                scrubbing = false; showControls();
            }
        });
        controls.addView(timeline, size(-1, 24));
        videoFrame.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        videoFrame.setOnClickListener(v -> toggleControlsVisibility());
        mediaBody = new LinearLayout(this);
        mediaBody.setOrientation(LinearLayout.VERTICAL);
        root.addView(mediaBody, new LinearLayout.LayoutParams(-1, 0, 1));
        playerTop = new LinearLayout(this);
        mediaBody.addView(playerTop, size(-1, -2));
        playerTop.addView(videoFrame, size(-1, -2));
        relatedScroll = new ScrollView(this);
        relatedScroll.setFillViewport(false);
        relatedScroll.setVerticalScrollBarEnabled(false);
        LinearLayout related = new LinearLayout(this);
        related.setOrientation(LinearLayout.VERTICAL);
        related.setPadding(dp(10), dp(8), dp(8), dp(12));
        TextView relatedTitle = label("Ещё видео из раздела", 17, primary);
        relatedTitle.setTypeface(Typeface.DEFAULT_BOLD);
        related.addView(relatedTitle, size(-1, 38));
        for (VideoItem candidate : relatedVideos) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(surfaceColor, 12));
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(0xff17324b);
            card.addView(image, size(-1, 122));
            ((TubeApplication) getApplication()).imageLoader().load(candidate.source,
                    candidate.thumbnail, image, dp(240), dp(122));
            TextView name = label(candidate.title, 14, primary);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(9), dp(7), dp(9), dp(3));
            card.addView(name, size(-1, -2));
            TextView source = label(candidate.source + " · "
                    + VideoPresentation.channel(candidate), 12, SECONDARY);
            source.setMaxLines(1);
            source.setEllipsize(TextUtils.TruncateAt.END);
            source.setPadding(dp(9), 0, dp(9), dp(8));
            card.addView(source, size(-1, -2));
            LinearLayout.LayoutParams cardParams = size(-1, -2);
            cardParams.bottomMargin = dp(10);
            related.addView(card, cardParams);
            card.setOnClickListener(v -> {
                if (player != null) player.pause();
                VideoActions.play(this, candidate, relatedVideos);
                finish();
            });
        }
        if (relatedVideos.isEmpty()) related.addView(label(
                "Другие видео появятся при открытии из каталога", 13, SECONDARY), size(-1, -2));
        relatedScroll.addView(related);
        relatedScroll.setVisibility(View.GONE);
        playerTop.addView(relatedScroll, size(0, -1));

        detailsScroll = new ScrollView(this);
        detailsScroll.setFillViewport(true);
        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(dp(16), dp(17), dp(16), dp(30));
        TextView title = label(video.title, 20, primary);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        details.addView(title, size(-1, -2));
        List<String> facts = new ArrayList<>();
        if (!VideoPresentation.views(video).isEmpty()) facts.add(VideoPresentation.views(video));
        if (!VideoPresentation.published(video).isEmpty()) facts.add(VideoPresentation.published(video));
        if (video.isLive) facts.add("Сейчас в эфире");
        TextView metrics = label(TextUtils.join(" · ", facts), 13, SECONDARY);
        metrics.setPadding(0, dp(7), 0, dp(18));
        details.addView(metrics, size(-1, -2));

        channelRow = new LinearLayout(this);
        channelRow.setGravity(Gravity.CENTER_VERTICAL);
        String channel = VideoPresentation.channel(video);
        TextView avatar = label(channel.substring(0, 1).toUpperCase(), 19, Color.WHITE);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(round(0xff315679, 24));
        channelRow.addView(avatar, size(44, 44));
        TextView channelText = label(channel + "\n" + video.source, 14, primary);
        channelText.setPadding(dp(11), 0, dp(4), 0);
        channelRow.addView(channelText, new LinearLayout.LayoutParams(0, dp(50), 1));
        if (!video.channelId.isEmpty()) {
            subscribeButton = label("", 13, TvAppearancePreferences.theme(this) == 2
                    ? Color.WHITE : BACKGROUND);
            subscribeButton.setGravity(Gravity.CENTER);
            subscribeButton.setPadding(dp(10), 0, dp(10), 0);
            subscribeButton.setBackground(round(ACCENT, 18));
            subscribeButton.setOnClickListener(v -> toggleSubscription());
            channelRow.addView(subscribeButton, size(-2, 36));
        }
        details.addView(channelRow, size(-1, 52));

        detailActions = new LinearLayout(this);
        detailActions.setPadding(0, dp(12), 0, dp(10));
        favoriteButton = action(detailActions, "♡  Избранное", this::toggleFavorite);
        action(detailActions, "↗  Поделиться", this::shareVideo);
        if (!video.channelId.isEmpty())
            action(detailActions, "▣  Видео канала", () -> VideoActions.openChannel(this, video));
        if (!video.isLive) action(detailActions, "↓  Скачать", this::downloadVideo);
        action(detailActions, "⚙  Скорость", this::chooseSpeed);
        action(detailActions, "HQ", this::chooseQuality);
        action(detailActions, "▣ ТВ", () -> VideoActions.openOnTv(this, video));
        pageFullscreenButton = action(detailActions, "⛶  На весь экран", this::toggleFullscreen);
        HorizontalScrollView actionScroll = new HorizontalScrollView(this);
        actionScroll.setHorizontalScrollBarEnabled(false);
        actionScroll.addView(detailActions, new HorizontalScrollView.LayoutParams(-2, dp(70)));
        details.addView(actionScroll, size(-1, 70));
        commentsButton = label("▤  Комментарии  ›", 16, primary);
        commentsButton.setGravity(Gravity.CENTER_VERTICAL);
        commentsButton.setPadding(dp(15), 0, dp(15), 0);
        commentsButton.setBackground(round(surfaceColor, 12));
        commentsButton.setOnClickListener(v -> showComments());
        commentsButton.setVisibility(video.isLive ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams commentsParams = size(-1, 56);
        commentsParams.bottomMargin = dp(14);
        details.addView(commentsButton, commentsParams);
        if (video.subtitle != null && !video.subtitle.isEmpty()) {
            TextView description = label(video.subtitle, 14, SECONDARY);
            description.setPadding(0, dp(12), 0, dp(12));
            details.addView(description, size(-1, -2));
        }
        portraitRelated = new LinearLayout(this);
        portraitRelated.setOrientation(LinearLayout.VERTICAL);
        portraitRelated.setPadding(0, dp(20), 0, dp(8));
        TextView nextTitle = label("Далее", 19, primary);
        nextTitle.setTypeface(Typeface.DEFAULT_BOLD);
        portraitRelated.addView(nextTitle, size(-1, 42));
        for (VideoItem candidate : relatedVideos) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(0xff17324b);
            card.addView(image, size(128, 76));
            ((TubeApplication) getApplication()).imageLoader().load(candidate.source,
                    candidate.thumbnail, image, dp(128), dp(76));
            LinearLayout description = new LinearLayout(this);
            description.setOrientation(LinearLayout.VERTICAL);
            description.setPadding(dp(10), 0, 0, 0);
            TextView name = label(candidate.title, 15, primary);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            description.addView(name, size(-1, -2));
            TextView channelName = label(VideoPresentation.channel(candidate), 12, SECONDARY);
            channelName.setMaxLines(1);
            channelName.setEllipsize(TextUtils.TruncateAt.END);
            description.addView(channelName, size(-1, -2));
            card.addView(description, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams cardParams = size(-1, 84);
            cardParams.bottomMargin = dp(8);
            portraitRelated.addView(card, cardParams);
            card.setOnClickListener(v -> {
                if (player != null) player.pause();
                VideoActions.play(this, candidate, relatedVideos);
                finish();
            });
        }
        portraitRelated.setVisibility(relatedVideos.isEmpty() ? View.GONE : View.VISIBLE);
        details.addView(portraitRelated, size(-1, -2));
        detailsScroll.addView(details);
        mediaBody.addView(detailsScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        updateActions();
        return root;
    }

    private void applyOrientation() {
        if (pipMode) {
            toolbar.setVisibility(View.GONE);
            detailsScroll.setVisibility(View.GONE);
            relatedScroll.setVisibility(View.GONE);
            mediaBody.setOrientation(LinearLayout.VERTICAL);
            mediaBody.setPadding(0, 0, 0, 0);
            playerTop.setOrientation(LinearLayout.VERTICAL);
            playerTop.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
            videoFrame.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
            controls.setVisibility(View.GONE);
            FrameLayout.LayoutParams captionLayout = (FrameLayout.LayoutParams) captionText.getLayoutParams();
            captionLayout.bottomMargin = dp(8);
            captionText.setLayoutParams(captionLayout);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            ViewCompat.requestApplyInsets(root);
            videoFrame.post(this::fitSurface);
            return;
        }
        boolean fullscreen = isFullscreen();
        boolean split = isTabletLandscape() && !fullscreen;
        toolbar.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        detailsScroll.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        mediaBody.setOrientation(LinearLayout.VERTICAL);
        mediaBody.setPadding(split ? dp(14) : 0, 0, split ? dp(14) : 0, 0);
        playerTop.setOrientation(split ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        playerTop.setLayoutParams(fullscreen || split
                ? new LinearLayout.LayoutParams(-1, 0, 1) : size(-1, -2));
        relatedScroll.setVisibility(split ? View.VISIBLE : View.GONE);
        portraitRelated.setVisibility(split || relatedVideos.isEmpty() ? View.GONE : View.VISIBLE);
        videoFrame.setLayoutParams(split
                ? new LinearLayout.LayoutParams(0, -1, 0.65f)
                : fullscreen ? new LinearLayout.LayoutParams(-1, 0, 1)
                : size(-1, -2));
        relatedScroll.setLayoutParams(split
                ? new LinearLayout.LayoutParams(0, -1, 0.35f) : size(0, -1));
        detailsScroll.setLayoutParams(split
                ? size(-1, 150)
                : new LinearLayout.LayoutParams(-1, 0, 1));
        channelRow.setVisibility(split ? View.GONE : View.VISIBLE);
        detailActions.setOrientation(LinearLayout.HORIZONTAL);
        pageFullscreenButton.setVisibility(split ? View.VISIBLE : View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(fullscreen
                ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : TvAppearancePreferences.theme(this) == 2
                        ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        fullscreenButton.setContentDescription(fullscreen
                ? "Выйти из полноэкранного режима" : "На весь экран");
        fullscreenButton.setText(fullscreen ? "⤢" : "⛶");
        fullscreenButton.setVisibility(View.VISIBLE);
        fullscreenButton.setTextColor(fullscreen ? ACCENT : Color.WHITE);
        aspectButton.setVisibility(fullscreen ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams captionLayout = (FrameLayout.LayoutParams) captionText.getLayoutParams();
        captionLayout.bottomMargin = dp(82);
        captionText.setLayoutParams(captionLayout);
        ViewCompat.requestApplyInsets(root);
        videoFrame.requestLayout();
        videoFrame.post(this::fitSurface);
        showControls();
    }

    private boolean isFullscreen() {
        return portraitFullscreen || (landscapeFullscreen
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
    }

    private boolean isTabletLandscape() {
        Configuration configuration = getResources().getConfiguration();
        return TabletLayout.isTablet(configuration.smallestScreenWidthDp)
                && configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void toggleFullscreen() {
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE)
            landscapeFullscreen = !landscapeFullscreen;
        else portraitFullscreen = !portraitFullscreen;
        applyOrientation();
    }

    private void enterWindowMode() {
        if (Build.VERSION.SDK_INT < 26 || !getPackageManager().hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, "Оконный режим недоступен на этом устройстве", Toast.LENGTH_SHORT).show();
            return;
        }
        if (player == null || streamUrl == null || failed) {
            Toast.makeText(this, "Дождитесь запуска видео", Toast.LENGTH_SHORT).show();
            return;
        }
        float ratio = videoWidth > 0 && videoHeight > 0
                ? videoWidth * pixelRatio / videoHeight : 16f / 9f;
        ratio = Math.max(.45f, Math.min(2.3f, ratio));
        PictureInPictureParams params = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(Math.round(ratio * 1000), 1000)).build();
        pipMode = true;
        try {
            if (enterPictureInPictureMode(params)) {
                applyOrientation();
                updateScreenAwake();
            } else {
                pipMode = false;
                Toast.makeText(this, "Оконный режим недоступен", Toast.LENGTH_SHORT).show();
            }
        } catch (RuntimeException error) {
            pipMode = false;
            CrashLog.save(this, error);
            Toast.makeText(this, "Не удалось открыть оконный режим", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean inWindowMode() {
        return pipMode || Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode();
    }

    @Override public void onPictureInPictureModeChanged(boolean inPictureInPictureMode,
            Configuration configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, configuration);
        pipMode = inPictureInPictureMode;
        applyOrientation();
        updateScreenAwake();
        if (!pipMode && backgroundStarted && isInteractive()) resumeFromBackground();
    }

    private void cycleAspect() {
        aspectMode = (aspectMode + 1) % 4;
        updateAspectButton();
        fitSurface();
    }

    private void updateAspectButton() {
        String[] labels = {"Авто", "Заполн.", "16:9", "4:3"};
        aspectButton.setText(labels[aspectMode]);
        aspectButton.setContentDescription("Соотношение сторон: " + labels[aspectMode]);
    }

    private void fitSurface() {
        if (videoWidth <= 0 || videoHeight <= 0 || videoFrame.getWidth() <= 0
                || videoFrame.getHeight() <= 0) return;
        float width = videoWidth * pixelRatio;
        float frameWidth = videoFrame.getWidth();
        float frameHeight = videoFrame.getHeight();
        float scale = Math.min(frameWidth / width, frameHeight / videoHeight);
        int fittedWidth = Math.max(1, Math.round(width * scale));
        int fittedHeight = Math.max(1, Math.round(videoHeight * scale));
        int effectiveAspect = !isFullscreen() && TabletLayout.isTablet(
                getResources().getConfiguration().smallestScreenWidthDp) ? 0 : aspectMode;
        if (effectiveAspect == 1) {
            fittedWidth = videoFrame.getWidth();
            fittedHeight = videoFrame.getHeight();
            float videoAspect = width / videoHeight;
            float frameAspect = frameWidth / frameHeight;
            surface.setCrop(videoAspect > frameAspect ? frameAspect / videoAspect : 1f,
                    videoAspect < frameAspect ? videoAspect / frameAspect : 1f);
        } else if (effectiveAspect == 2 || effectiveAspect == 3) {
            float ratio = effectiveAspect == 2 ? 16f / 9f : 4f / 3f;
            fittedWidth = Math.min(videoFrame.getWidth(), Math.round(frameHeight * ratio));
            fittedHeight = Math.min(videoFrame.getHeight(), Math.round(frameWidth / ratio));
            surface.setCrop(1f, 1f);
        } else {
            surface.setCrop(1f, 1f);
        }
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (params.width == fittedWidth && params.height == fittedHeight) return;
        surface.setLayoutParams(new FrameLayout.LayoutParams(
                fittedWidth, fittedHeight, Gravity.CENTER));
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        landscapeFullscreen = !isTabletLandscape();
        applyOrientation();
    }

    private TextView addControl(LinearLayout row, String text, Runnable action) {
        TextView button = label(text, 19, Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(v -> { action.run(); showControls(); });
        row.addView(button, size(44, 44));
        return button;
    }

    private TextView action(LinearLayout row, String text, Runnable callback) {
        TextView button = label(text, 13, primary);
        button.setGravity(Gravity.CENTER);
        button.setBackground(round(surfaceColor, 18));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(144), dp(44));
        params.rightMargin = dp(8);
        row.addView(button, params);
        button.setOnClickListener(v -> callback.run());
        return button;
    }

    private void resolveStream() {
        resolver.execute(() -> {
            try {
                PlaybackInfo info = new StreamResolver().resolveForPlayback(video.playUrl, false);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    streamUrl = info.streamUrl;
                    streamMimeType = info.streamMimeType;
                    streamSubtitles = info.subtitles;
                    if (started) startPlayer();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) showError("Видео недоступно: " + error.getMessage());
                });
            }
        });
    }

    private void startPlayer() {
        if (!started || player != null || streamUrl == null) return;
        try {
            player = PlaybackEngineFactory.create(this, video.source, video.pageUrl,
                    false, 0, false, video.isLive);
            Surface output = surface.getVideoSurface();
            if (output != null) player.setVideoSurface(output);
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    updateScreenAwake();
                    if (state == Player.STATE_READY) {
                        playbackReachedReady = true;
                        loading.setVisibility(View.GONE);
                        errorText.setVisibility(View.GONE);
                        showControls();
                    } else if (state == Player.STATE_ENDED) {
                        if (video.isLive && liveRetries < liveRetryLimit()) {
                            scheduleLiveRetry();
                        } else {
                            if (video.isLive) TvChannelStore.playbackStatus(
                                    MobilePlayerActivity.this, video, TvChannelStore.Status.PAUSED);
                            if (video.isLive) showControls();
                            else handleVideoEnd();
                        }
                    }
                }
                @Override public void onIsPlayingChanged(boolean playing) {
                    if (playing && !video.isLive)
                        UnavailableVideoStore.remove(MobilePlayerActivity.this, video);
                    if (playing && video.isLive && !tvChannelSuccessRecorded) {
                        tvChannelSuccessRecorded = true;
                        TvChannelStore.playbackStatus(MobilePlayerActivity.this, video,
                                TvChannelStore.Status.AVAILABLE);
                    }
                    updateScreenAwake(); updateProgress(); scheduleHide();
                    updateHeadsetControls();
                }
                @Override public void onPlayWhenReadyChanged(boolean ready, int reason) {
                    updateScreenAwake();
                }
                @Override public void onVideoSizeChanged(VideoSize size) {
                    videoWidth = size.width;
                    videoHeight = size.height;
                    pixelRatio = size.pixelWidthHeightRatio > 0 ? size.pixelWidthHeightRatio : 1f;
                    videoFrame.post(MobilePlayerActivity.this::fitSurface);
                }
                @Override public void onTracksChanged(Tracks tracks) {
                    boolean available = false;
                    for (Tracks.Group group : tracks.getGroups())
                        if (group.getType() == C.TRACK_TYPE_TEXT)
                            for (int i = 0; i < group.length; i++)
                                if (group.isTrackSupported(i)) available = true;
                    captionsButton.setVisibility(available ? View.VISIBLE : View.GONE);
                    if (available && !captionsDisabled) selectPreferredCaption(tracks);
                }
                @Override public void onCues(CueGroup cues) {
                    StringBuilder lines = new StringBuilder();
                    for (androidx.media3.common.text.Cue cue : cues.cues)
                        if (cue.text != null) {
                            if (lines.length() > 0) lines.append('\n');
                            lines.append(cue.text);
                        }
                    captionText.setText(lines.toString());
                    captionText.setVisibility(!captionsDisabled && lines.length() > 0
                            ? View.VISIBLE : View.GONE);
                }
                @Override public void onPlayerError(PlaybackException error) {
                    if (BuildConfig.DEBUG) android.util.Log.w("RussTubeLivePlayback",
                            "source=" + video.source + " code=" + error.getErrorCodeName(), error);
                    if (video.isLive && error.errorCode >= 2000 && error.errorCode < 3000
                            && liveRetries < liveRetryLimit()) scheduleLiveRetry();
                    else if (PlaybackRecoveryPolicy.shouldRefreshVod(video.isLive,
                            playbackReachedReady, vodRefreshAttempted, error.errorCode)) {
                        vodRefreshAttempted = true;
                        ui.post(MobilePlayerActivity.this::refreshVodStream);
                    } else showError("Ошибка воспроизведения: " + error.getErrorCodeName());
                }
            });
            player.setMediaItem(PlaybackEngineFactory.mediaItem(streamUrl, streamMimeType)
                    .buildUpon().setSubtitleConfigurations(streamSubtitles).build());
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, captionsDisabled).build());
            if (resumePosition > 0) player.seekTo(resumePosition);
            player.setPlaybackSpeed(StateStore.playbackSpeed(this));
            player.setPlayWhenReady(autoResume);
            player.prepare();
            ui.post(ticker);
        } catch (Throwable error) {
            CrashLog.save(getApplicationContext(), error);
            showError("Не удалось запустить плеер");
        }
    }

    private void showError(String text) {
        if (video.isLive) TvChannelStore.playbackStatus(this, video,
                TvChannelStore.failureStatus(text));
        else if (!playbackReachedReady) UnavailableVideoStore.add(this, video);
        failed = true; updateScreenAwake();
        loading.setVisibility(View.GONE);
        errorText.setVisibility(View.VISIBLE);
        errorText.setText(text + "\nОткройте видео на платформе кнопкой ↗");
    }

    private void chooseEndAction() {
        new AlertDialog.Builder(this).setTitle("После окончания видео")
                .setSingleChoiceItems(END_ACTIONS, endAction, (dialog, selected) -> {
                    if (selected == END_NEXT && relatedVideos.isEmpty()) {
                        Toast.makeText(this, "В «Далее» пока нет следующего видео",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    endAction = selected;
                    StateStore.saveMobileEndAction(this, selected);
                    updateEndActionButton();
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show();
    }

    private void updateEndActionButton() {
        if (endActionButton == null) return;
        endActionButton.setText(endAction == END_REPEAT ? "↻" : endAction == END_NEXT
                ? "⇥" : endAction == END_CLOSE ? "×" : "⋯");
        endActionButton.setContentDescription("После окончания видео: " + END_ACTIONS[endAction]);
    }

    private void handleVideoEnd() {
        saveProgress();
        if (endAction == END_REPEAT && player != null) {
            resumePosition = 0;
            vodRefreshAttempted = false;
            player.seekTo(0);
            player.play();
        } else if (endAction == END_NEXT && !relatedVideos.isEmpty()) {
            VideoActions.play(this, relatedVideos.get(0), relatedVideos);
            finish();
        } else if (endAction == END_CLOSE) {
            finish();
        } else {
            showControls();
        }
    }

    private void scheduleLiveRetry() {
        if (!started || isFinishing() || liveRetries >= liveRetryLimit()) return;
        liveRetries++;
        tvChannelSuccessRecorded = false;
        failed = false;
        loading.setVisibility(View.VISIBLE);
        errorText.setVisibility(View.GONE);
        ui.postDelayed(() -> {
            if (!started || isFinishing() || isDestroyed()) return;
            if (player != null) {
                player.clearVideoSurface();
                player.release();
                player = null;
            }
            streamUrl = null;
            resumePosition = 0;
            resolveStream();
        }, 1500L * liveRetries);
    }

    private void refreshVodStream() {
        if (!started || isFinishing() || isDestroyed() || player == null) return;
        resumePosition = Math.max(0, player.getCurrentPosition());
        player.clearVideoSurface();
        player.release();
        player = null;
        streamUrl = null;
        failed = false;
        loading.setVisibility(View.VISIBLE);
        errorText.setVisibility(View.VISIBLE);
        errorText.setText("Обновляю адрес видео…");
        resolveStream();
    }

    private int liveRetryLimit() {
        return TvChannelStore.find(this, video) == null ? 2 : 1;
    }

    private void toggleCaptions() {
        if (player == null) return;
        captionsDisabled = !captionsDisabled;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, captionsDisabled).build());
        if (!captionsDisabled) selectPreferredCaption(player.getCurrentTracks());
        else captionText.setVisibility(View.GONE);
        captionsButton.setAlpha(captionsDisabled ? .5f : 1f);
        captionsButton.setContentDescription(captionsDisabled ? "Включить субтитры" : "Выключить субтитры");
    }

    private void selectPreferredCaption(Tracks tracks) {
        if (player == null || captionsDisabled) return;
        String code = CaptionPreferences.LANGUAGE_CODES[CaptionPreferences.language(this)];
        Tracks.Group fallbackGroup = null;
        int fallbackTrack = -1;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                if (fallbackGroup == null || (group.getTrackFormat(i).language != null
                        && !group.getTrackFormat(i).language.isEmpty()
                        && (fallbackTrack < 0 || fallbackGroup.getTrackFormat(fallbackTrack).language == null
                        || fallbackGroup.getTrackFormat(fallbackTrack).language.isEmpty()))) {
                    fallbackGroup = group;
                    fallbackTrack = i;
                }
                String language = group.getTrackFormat(i).language;
                if (!code.isEmpty() && language != null && language.startsWith(code)) {
                    selectCaptionTrack(group, i);
                    return;
                }
            }
        }
        if (fallbackGroup != null) selectCaptionTrack(fallbackGroup, fallbackTrack);
    }

    private void selectCaptionTrack(Tracks.Group group, int track) {
        if (group.isTrackSelected(track)) return;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setOverrideForType(new TrackSelectionOverride(
                        group.getMediaTrackGroup(), track)).build());
    }

    private void showControls() {
        if (pipMode) return;
        controls.setVisibility(View.VISIBLE);
        updateProgress();
        scheduleHide();
    }

    private void toggleControlsVisibility() {
        if (controls.getVisibility() == View.VISIBLE) controls.setVisibility(View.GONE);
        else showControls();
    }

    private void scheduleHide() {
        ui.removeCallbacks(hideControls);
        if (player != null && player.isPlaying() && !scrubbing) ui.postDelayed(hideControls, 10_000);
    }

    private void updateProgress() {
        if (player == null) return;
        long position = Math.max(0, player.getCurrentPosition());
        long duration = player.getDuration();
        if (!scrubbing) {
            time.setText(format(position) + " / " + (validDuration() ? format(duration) : "—"));
            timeline.setProgress(validDuration() ? (int) Math.min(1000, position * 1000 / duration) : 0);
        }
        playButton.setText(player.isPlaying() ? "Ⅱ" : "▶");
        if (started && System.currentTimeMillis() - lastSaved >= 5000) {
            saveProgress(); lastSaved = System.currentTimeMillis();
        }
    }

    private boolean validDuration() {
        return player != null && player.getDuration() > 0 && player.getDuration() != C.TIME_UNSET;
    }

    private void togglePlayback() {
        if (player == null) { openOfficial(); return; }
        if (player.isPlaying()) player.pause(); else player.play();
        updateProgress(); updateScreenAwake();
        updateHeadsetControls();
    }

    private void updateHeadsetControls() {
        if (headsetControls != null) headsetControls.update(player != null && player.isPlaying(),
                player == null ? 0 : player.getCurrentPosition());
    }

    private void seek(long delta) {
        if (player == null) return;
        long target = Math.max(0, player.getCurrentPosition() + delta);
        if (validDuration()) target = Math.min(target, player.getDuration());
        player.seekTo(target);
    }

    private void chooseSpeed() {
        final float[] values = {.75f, 1f, 1.25f, 1.5f, 2f};
        String[] labels = {"0,75×", "1×", "1,25×", "1,5×", "2×"};
        new AlertDialog.Builder(this).setTitle("Скорость воспроизведения")
                .setItems(labels, (dialog, selected) -> {
                    if (player != null) player.setPlaybackSpeed(values[selected]);
                    StateStore.savePlaybackSpeed(this, values[selected]);
                }).show();
    }

    private void chooseQuality() {
        int[] heights = {0, 360, 720, 1080};
        String[] labels = {"Авто", "До 360p", "До 720p", "До 1080p"};
        new AlertDialog.Builder(this).setTitle("Качество видео")
                .setItems(labels, (dialog, selected) -> {
                    if (player == null) return;
                    int height = heights[selected];
                    player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                            .setMaxVideoSize(height == 0 ? 3840 : (height * 16 + 8) / 9,
                                    height == 0 ? 2160 : height).build());
                }).show();
    }

    private void toggleFavorite() {
        try {
            FavoriteStore.set(this, video, !FavoriteStore.contains(this, video));
            updateActions();
        } catch (Exception error) { Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void toggleSubscription() {
        try {
            SubscriptionStore.set(this, video, !SubscriptionStore.contains(this, video));
            updateActions();
        } catch (Exception error) { Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void updateActions() {
        favoriteButton.setText(FavoriteStore.contains(this, video) ? "♥  Сохранено" : "♡  Избранное");
        if (subscribeButton != null) subscribeButton.setText(
                SubscriptionStore.contains(this, video) ? "Вы подписаны" : "Подписаться");
    }

    private void shareVideo() {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, video.pageUrl);
        startActivity(Intent.createChooser(share, "Поделиться видео"));
    }

    private void downloadVideo() {
        Toast.makeText(this, "Проверяю доступный файл…", Toast.LENGTH_SHORT).show();
        resolver.execute(() -> {
            try {
                String address = VideoDownload.resolve(video);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    pendingDownloadUrl = address;
                    Intent document = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("video/mp4")
                            .putExtra(Intent.EXTRA_TITLE, video.title.replaceAll(
                                    "[\\\\/:*?\"<>|]", "_") + ".mp4");
                    startActivityForResult(document, CREATE_VIDEO_DOCUMENT);
                });
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CREATE_VIDEO_DOCUMENT) return;
        String address = pendingDownloadUrl;
        pendingDownloadUrl = null;
        if (resultCode == RESULT_OK && data != null && data.getData() != null && address != null) {
            Toast.makeText(this, "Скачивание началось", Toast.LENGTH_SHORT).show();
            VideoDownload.save(this, video.source, video.pageUrl, address, data.getData());
        }
    }

    private void showComments() {
        if (!VideoComments.supported(video)) {
            new AlertDialog.Builder(this).setTitle("Комментарии")
                    .setMessage("Комментарии этого видео можно посмотреть на площадке.")
                    .setPositiveButton("Открыть", (dialog, which) -> openOfficial())
                    .setNegativeButton("Закрыть", null).show();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView loadingComments = label("Загрузка комментариев…", 15, primary);
        list.addView(loadingComments, size(-1, -2));
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Комментарии")
                .setView(scroll).setNegativeButton("Закрыть", null).create();
        dialog.show();
        resolver.execute(() -> {
            try {
                VideoComments.Page page = VideoComments.load(video);
                runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    dialog.setTitle("Комментарии · " + page.total);
                    commentsButton.setText("▤  Комментарии · " + page.total + "  ›");
                    list.removeAllViews();
                    if (page.entries.isEmpty()) list.addView(
                            label("Комментариев пока нет", 15, SECONDARY), size(-1, -2));
                    for (VideoComments.Entry entry : page.entries) {
                        TextView author = label(entry.author, 15, primary);
                        author.setTypeface(Typeface.DEFAULT_BOLD);
                        list.addView(author, size(-1, -2));
                        TextView body = label(Html.fromHtml(entry.text).toString().trim(), 14, SECONDARY);
                        LinearLayout.LayoutParams params = size(-1, -2);
                        params.bottomMargin = dp(18);
                        list.addView(body, params);
                    }
                    if (page.total > page.entries.size()) {
                        TextView more = label("Остальные комментарии на площадке  ›", 14, ACCENT);
                        more.setPadding(0, dp(8), 0, dp(8));
                        more.setOnClickListener(v -> openOfficial());
                        list.addView(more, size(-1, -2));
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (dialog.isShowing()) loadingComments.setText(
                            "Не удалось загрузить комментарии. Попробуйте открыть видео на площадке.");
                });
            }
        });
    }

    private void saveProgress() {
        if (player == null) return;
        long position = Math.max(0, player.getCurrentPosition());
        long duration = validDuration() ? player.getDuration() : knownDuration;
        if (duration > 0) knownDuration = duration;
        StateStore.savePlayerPosition(this, video.source, video.pageUrl, position);
        WatchProgressStore.save(this, video.source, video.pageUrl, position, duration);
        if (!recorded && WatchProgressStore.isViewed(position, duration)) {
            WatchHistoryStore.record(this, video.withDuration(duration), false, 0, false);
            recorded = true;
        }
    }

    private void updateScreenAwake() {
        boolean awake = PlaybackScreenPolicy.shouldKeepAwake(started, focused || pipMode,
                player != null && player.getPlayWhenReady(),
                player == null ? Player.STATE_IDLE : player.getPlaybackState(), failed);
        if (awake) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (videoFrame != null) videoFrame.setKeepScreenOn(awake);
    }

    private void openOfficial() {
        if (video.pageUrl == null || video.pageUrl.isEmpty()) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(video.pageUrl))); }
        catch (Exception error) { Toast.makeText(this, "Не удалось открыть платформу", Toast.LENGTH_SHORT).show(); }
    }

    private void startBackgroundAudio() {
        Intent background = new Intent(this, AudioPlaybackService.class)
                .setAction(AudioPlaybackService.ACTION_PLAY);
        if (getIntent().getExtras() != null) background.putExtras(getIntent().getExtras());
        background.putExtra("background_request", AudioPlaybackService.prepareStart(this));
        background.putExtra("stream_url", streamUrl);
        background.putExtra("stream_mime_type", streamMimeType);
        background.putExtra("resume_position", player.getCurrentPosition());
        background.putExtra("duration_ms", knownDuration);
        background.putExtra("playback_speed", player.getPlaybackParameters().speed);
        try {
            ContextCompat.startForegroundService(this, background);
            backgroundStarted = true;
        } catch (RuntimeException error) {
            CrashLog.save(this, error);
            backgroundStarted = false;
        }
    }

    private boolean isInteractive() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power == null || power.isInteractive();
    }

    private void handoffToBackgroundAudio() {
        if (backgroundStarted || player == null || !player.getPlayWhenReady()
                || streamUrl == null || failed || isFinishing()) return;
        saveProgress();
        startBackgroundAudio();
        if (backgroundStarted) player.pause();
    }

    private void resumeFromBackground() {
        if (!backgroundStarted) return;
        boolean resumePlaying = AudioPlaybackService.shouldAutoResume();
        long position = AudioPlaybackService.takePosition(this, video, resumePosition);
        resumePosition = position;
        backgroundStarted = false;
        autoResume = resumePlaying;
        if (player != null) {
            player.seekTo(position);
            if (resumePlaying) player.play(); else player.pause();
            showControls();
        } else if (started && streamUrl != null) startPlayer();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5804);
        }
    }

    @Override protected void onStart() {
        super.onStart(); started = true; updateScreenAwake();
        if (pipMode && surface != null) surface.onResume();
        if (pipMode && backgroundStarted && isInteractive()) resumeFromBackground();
        if (headsetControls != null) headsetControls.setActive(true);
        if (streamUrl != null && player == null) startPlayer();
        else if (player != null) ui.post(ticker);
    }

    @Override protected void onResume() {
        super.onResume(); if (surface != null) surface.onResume();
        resumeFromBackground();
    }

    @Override protected void onPause() {
        if (!inWindowMode() || !isInteractive()) handoffToBackgroundAudio();
        if (surface != null && !inWindowMode()) surface.onPause();
        super.onPause();
    }

    @Override protected void onStop() {
        handoffToBackgroundAudio();
        saveProgress(); started = false; updateScreenAwake();
        ui.removeCallbacks(ticker); ui.removeCallbacks(hideControls);
        if (player != null) player.pause();
        if (surface != null && inWindowMode()) surface.onPause();
        if (headsetControls != null) headsetControls.setActive(false);
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.getBooleanExtra("resume_background_audio", false)) return;
        setIntent(intent);
        if (!java.util.Objects.equals(intent.getStringExtra("page_url"), video.pageUrl)) {
            recreate();
            return;
        }
        boolean resumePlaying = AudioPlaybackService.shouldAutoResume();
        long position = AudioPlaybackService.takePosition(this, video, resumePosition);
        backgroundStarted = false;
        autoResume = resumePlaying;
        resumePosition = position;
        if (player != null) {
            player.seekTo(position);
            if (resumePlaying) player.play(); else player.pause();
            showControls();
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        focused = hasFocus; updateScreenAwake();
    }

    @Override public void onBackPressed() {
        if (portraitFullscreen && getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT) {
            portraitFullscreen = false;
            applyOrientation();
        } else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("portrait_fullscreen", portraitFullscreen);
        state.putBoolean("landscape_fullscreen", landscapeFullscreen);
        state.putInt("aspect_mode", aspectMode);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (screenReceiverRegistered) unregisterReceiver(screenOffReceiver);
        if (isFinishing() && backgroundStarted) AudioPlaybackService.stopPlayback(this);
        resolver.shutdownNow(); ui.removeCallbacksAndMessages(null);
        if (headsetControls != null) headsetControls.release();
        if (player != null) { player.clearVideoSurface(); player.release(); player = null; }
        if (surface != null) surface.release();
        updateScreenAwake();
        super.onDestroy();
    }

    private TextView label(String text, int sp, int color) {
        TextView value = new TextView(this);
        value.setText(text == null ? "" : text);
        value.setTextSize(sp); value.setTextColor(color);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    private GradientDrawable round(int color, int radius) {
        return MobileAuroraTheme.round(color, dp(radius));
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width),
                height < 0 ? height : dp(height));
    }

    private static String format(long ms) {
        long seconds = Math.max(0, ms / 1000);
        return seconds >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600,
                seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}

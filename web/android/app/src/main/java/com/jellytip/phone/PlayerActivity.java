package com.jellytip.phone;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.ui.PlayerView;
import com.getcapacitor.JSObject;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

/**
 * Full-screen IPTV player (see {@link PlayerPlugin}). TS and HLS play natively; AC-3/E-AC-3 and other audio the
 * device can't decode goes through the FFmpeg extension. Live streams reconnect on network stalls (the link stays
 * valid for hours); an HTTP refusal (410 stale, 403 expired, 409 full…) closes the player with the status and the
 * server's X-Iptv-Error so the web app can renew or explain. Back closes.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends AppCompatActivity {

    static final String EXTRA_URL = "url";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_MIME = "mime";
    static final String EXTRA_LIVE = "live";
    static final String EXTRA_RESUME_MS = "resumeMs";
    static final String EXTRA_NOTE = "note";
    static final String EXTRA_GROWING = "growing";
    /** A catch-up of the programme on now opened from the web (From kick-off on the late-join card): not live, but watched for stalls. */
    static final String EXTRA_CATCH_UP = "catchUp";
    static final String EXTRA_CHANNEL_ID = "channelId";
    static final String EXTRA_ALT_IDS = "altIds";
    static final String EXTRA_ALT_NAMES = "altNames";
    static final String EXTRA_PROG_START = "programmeStart";
    static final String EXTRA_PROG_STOP = "programmeStop";
    static final String RESULT_CHANNEL_ID = "channelId";
    static final String EXTRA_PHASE = "phase";
    static final String EXTRA_STARTS_AT = "startsAt";
    static final String EXTRA_PRE_ALT_IDS = "preAltIds";
    static final String EXTRA_PRE_ALT_NAMES = "preAltNames";
    static final String EXTRA_MATCH_ID = "matchId";
    static final String EXTRA_API_BASE = "apiBase";
    static final String EXTRA_TOKEN = "token";
    static final String EXTRA_DESCRIPTION = "description";
    static final String EXTRA_UP_NEXT_TITLES = "upNextTitles";
    static final String EXTRA_UP_NEXT_STARTS = "upNextStarts";
    static final String EXTRA_FANTASY_ALERTS = "fantasyAlerts";
    static final String EXTRA_FLIP_ALERTS = "flipAlerts";
    /** sport.panelStyle: docked (default) | floating, for the landscape live drawer. */
    static final String EXTRA_PANEL_STYLE = "panelStyle";
    static final String EXTRA_DELAY_SEC = "delaySec";
    static final String EXTRA_AUDIO_LANGS = "audioLangs";
    static final String EXTRA_SUB_LANGS = "subtitleLangs";
    static final String EXTRA_ALWAYS_SUBS = "alwaysSubs";
    static final String EXTRA_SUBTITLES_SUPPORTED = "subtitlesSupported";
    static final String EXTRA_AUTO_MATCH_SUPPORTED = "autoMatchSupported";
    static final String EXTRA_EXT_SUB_RESTORING = "extSubRestoring";
    static final String EXTRA_START_OFFSET_MS = "startOffsetMs";
    /** Which open() this player answers (PlayerPlugin resolves that call when it closes). */
    static final String EXTRA_SESSION = "session";
    /** The web app's id for this open (PlayerPlugin.chapters only accepts its own). */
    static final String EXTRA_OPEN_ID = "openId";

    static final String RESULT_REASON = "reason";
    static final String RESULT_POSITION_MS = "positionMs";
    static final String RESULT_DURATION_MS = "durationMs";
    static final String RESULT_ERROR = "error";
    static final String RESULT_ERROR_CODE = "errorCode";
    static final String RESULT_HTTP_STATUS = "httpStatus";
    static final String RESULT_IPTV_ERROR = "iptvError";

    private static final long PROGRESS_MS = 30_000;
    private static final int MAX_RECONNECTS = 5;
    private static final long NOTE_MS = 6_000;
    private static final long STALL_MS = LiveStallPolicy.STALL_MS;
    /** Live: gather this much before resuming after a rebuffer (media3's 5 s ran dry again). Kept well under RELAYED_TRICKLE_STALL_MS. */
    private static final int LIVE_REBUFFER_MS = 7_000;
    private static final long PRE_CARD_MS = 10_000;
    private static final long URL_TIMEOUT_MS = 15_000;
    private static final long SEEK_BACK_MS = 10_000;
    private static final long SEEK_FORWARD_MS = 30_000;
    /** "Live" on a growing recording lands this far before the end of what is recorded so far. */
    private static final long LIVE_EDGE_MS = 10_000;
    /** Portrait: the video starts below the status bar / cutout area. */
    private static final int PORTRAIT_TOP_DP = 28;
    private static final String ALERT_CHANNEL = "live_alerts";
    private static final int ALERT_ID_BASE = 7_100;
    private static final long ALERT_TIMEOUT_MS = 120_000;
    private static final int PIP_PLAY_PAUSE = 1;
    private static final int PIP_LIVE = 2;
    private static final int PIP_CLOSE = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private PlayerView view;
    private ProgressBar spinner;
    private TextView titleView;
    private boolean live;
    /** The open player (one at a time), for [provideUrl] answers from the web app. */
    static volatile java.lang.ref.WeakReference<PlayerActivity> instance = new java.lang.ref.WeakReference<>(null);
    private String channelId;
    private String channelTitle;
    private final java.util.List<String[]> alternates = new java.util.ArrayList<>(); // {id, name}
    private final java.util.Set<String> tried = new java.util.HashSet<>();
    private long programmeStart;
    private long programmeStop;
    /** Watching the programme on now from its start (a catch-up link); "Back to live" returns. */
    private boolean fromKickOff;
    /** Going back to live after From kick-off failed: one request at a time. */
    private boolean kickOffFailing;
    static final String CATCHUP_FAILED = "Catch-up isn't working on this channel right now";
    static final String CATCHUP_STOPPED = "Catch-up stopped \u2014 back to live";
    /** A kick-off catch-up that "ends" before this far in never really played (the provider's empty archive). */
    private static final long KICKOFF_PLAYED_MS = 5_000;
    private TextView kickOffButton;
    /** In-event drawer (plan "In-event panel"); null when the web app passed no match / base. */
    private LiveStatsDrawer liveDrawer;
    private String matchId;
    /** Pre-game (plan "Pre-game state"): the event's real start (epoch ms) while the channel shows a holding screen. */
    private long startsAtMs;
    private android.widget.LinearLayout preCard;
    private TextView preText;
    private final java.util.List<String[]> preChannels = new java.util.ArrayList<>(); // {id, name}
    private long stalledSince;
    private int requestSeq;
    private final java.util.Map<Integer, UrlCallback> pending = new java.util.HashMap<>();

    interface UrlCallback {
        void onUrl(String url, String mime, String error);
    }
    private boolean growing;
    private boolean catchUpTarget;
    /** Set by "Live": once the reloaded recording is ready, jump near its (new) end. */
    private boolean toLiveEdge;
    private int session;
    volatile String openId = "";
    private FrameLayout root;
    /** One /live poller for the drawer, the portrait panel and flip alerts; null without a live match. */
    private LiveFeed liveFeed;
    /** Portrait: below the 16:9 video (match tabs, or the programme's title, description and up next). */
    private MatchPanel matchPanel;
    private LiveAlerts liveAlerts;
    private TextView infoButton;
    /** sport.flipAlerts: flips and moments also alert (toast / notification) while no live view shows. */
    private boolean flipAlertsOn = true;
    /** Language rules (see [applyLanguagePrefs]); [langDone]: the foreign-audio check ran or the viewer picked tracks. */
    private String[] audioLangs = new String[0];
    private String[] subLangs = new String[0];
    private boolean langDone;
    private boolean alwaysSubsOn;
    /** ExoPlayer's own subtitle languages before ours (from the phone's caption settings), put back after a channel switch. */
    private String[] defaultTextLangs = new String[0];
    /** Same-link reloads after a stall with no other channel, for the whole session (a flapping stream gives up). */
    private int stallReloads;
    private static final int MAX_STALL_RELOADS = 10;
    /** Reloads of a live stream that ended or froze; the count starts again after a quiet LIVE_RELOAD_WINDOW_MS. */
    private int liveReloads;
    private long lastLiveReload;
    private static final int MAX_LIVE_RELOADS = 10;
    private static final long LIVE_RELOAD_WINDOW_MS = 2 * 60_000;
    private String reloadChannel;
    private long lastClockReport;
    private long frozenPos = -1;
    private long frozenSince;
    private final PictureWatch pictureWatch = new PictureWatch();
    private final DropStormWatch dropWatch = new DropStormWatch();
    private final RxQuiet rxQuiet = new RxQuiet();
    private final LiveStallPolicy stallPolicy = new LiveStallPolicy();
    /** Live H.264 framing + one-shot Exynos HW->SW AVC fallback policy (replaces broken track-toggle soft resets). */
    private final LiveAvcPolicy avcPolicy = new LiveAvcPolicy();
    private boolean playerSwAvc;
    private long lastRecoveryAction;
    private static final long RECOVERY_GAP_MS = 10_000;
    private View stuckCard;
    private boolean reloadPending;
    private String recoveryChannel;
    /** Bumped whenever a recovery is scheduled or a link is replaced: a delayed callback of an older generation does nothing. */
    private int recoveryGen;
    private String videoDecoder = "none";
    /** Live only: what was drawn and dropped, and every wait, for the debug report. */
    private PlayLog playLog;
    private final java.util.concurrent.atomic.AtomicLong rxBytes = new java.util.concurrent.atomic.AtomicLong();
    /** Match info said 403 / unknown: no ⓘ for this match. */
    private boolean matchHidden;
    /** The opening note (bottom centre in landscape; a banner at the top of the panel in portrait). */
    private TextView noteView;
    private TextView liveButton;
    private TextView pipButton;
    private TextView rotateButton;
    private TextView tracksButton;
    private android.widget.LinearLayout tracksMenu;
    private android.widget.ScrollView tracksScroll;
    private int tracksControllerTimeout;
    private IptvSubController iptvSubs;
    private TextView centeredPlay;
    private TextView pauseFlash;
    private boolean wasPlaying;
    private final Runnable hidePauseFlash = () -> {
        if (this.closing || isAutoMatchActive()) return;
        if (pauseFlash != null) pauseFlash.setVisibility(View.GONE);
        updateCenteredPlay();
    };
    private boolean pipReceiverOn;
    private int alertSeq;
    /** Length at the last end of a growing recording: no growth since = it has finished, so close. */
    private long endedAt = -1;
    private boolean closing;
    private int reconnects;
    private MediaItem item;
    /** Shown and hidden with the controls (title, back, kick-off, Live). */
    private final java.util.List<View> overlays = new java.util.ArrayList<>();

    private final Runnable progressTick =
        new Runnable() {
            @Override
            public void run() {
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
                emitProgress();
                handler.postDelayed(this, PROGRESS_MS);
            }
        };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        String url = in.getStringExtra(EXTRA_URL);
        String mime = in.getStringExtra(EXTRA_MIME);
        live = in.getBooleanExtra(EXTRA_LIVE, false);
        growing = in.getBooleanExtra(EXTRA_GROWING, false);
        catchUpTarget = !live && in.getBooleanExtra(EXTRA_CATCH_UP, false);
        channelId = in.getStringExtra(EXTRA_CHANNEL_ID);
        recoveryChannel = channelId;
        channelTitle = in.getStringExtra(EXTRA_TITLE);
        String[] altIds = in.getStringArrayExtra(EXTRA_ALT_IDS);
        String[] altNames = in.getStringArrayExtra(EXTRA_ALT_NAMES);
        if (altIds != null) {
            for (int i = 0; i < altIds.length; i++) alternates.add(new String[] {altIds[i], altNames != null && i < altNames.length ? altNames[i] : altIds[i]});
        }
        if (channelId != null) tried.add(channelId);
        programmeStart = in.getLongExtra(EXTRA_PROG_START, 0);
        programmeStop = in.getLongExtra(EXTRA_PROG_STOP, 0);
        instance = new java.lang.ref.WeakReference<>(this);
        session = in.getIntExtra(EXTRA_SESSION, 0);
        String oid = in.getStringExtra(EXTRA_OPEN_ID);
        openId = oid == null ? "" : oid;
        long resumeMs = in.getLongExtra(EXTRA_RESUME_MS, 0);

        // Follow the phone's current orientation on entry, including when auto-rotate is disabled.
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        getContentResolver().registerContentObserver(android.provider.Settings.System.getUriFor(android.provider.Settings.System.ACCELEROMETER_ROTATION), false, rotationLockObserver);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new PlayerView(this);
        view.setKeepContentOnPlayerReset(true);
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
        root.addView(view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        root.addView(spinner, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));

        titleView = new TextView(this);
        titleView.setText(in.getStringExtra(EXTRA_TITLE));
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleView.setShadowLayer(8, 0, 2, Color.BLACK);
        titleView.setPadding(dp(64), dp(16), dp(24), dp(16));
        root.addView(titleView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        overlays.add(titleView);
        // On-screen back (live too): same as Android back
        TextView back = new TextView(this);
        back.setText("\u2039");
        back.setTextColor(Color.WHITE);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        back.setShadowLayer(8, 0, 2, Color.BLACK);
        back.setPadding(dp(18), dp(2), dp(18), dp(8));
        back.setContentDescription("Back");
        back.setMinWidth(dp(44));
        back.setMinHeight(dp(44));
        back.setOnClickListener(v -> close("back", null));
        root.addView(back, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        overlays.add(back);
        // Top-right buttons (with the controls): ⓘ match info, Live stats, From kick-off
        android.widget.LinearLayout topRight = new android.widget.LinearLayout(this);
        topRight.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams trp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        trp.topMargin = dp(16);
        trp.rightMargin = dp(24);
        root.addView(topRight, trp);
        overlays.add(topRight);
        tracksButton = pill("Tracks", 0xCC333333);
        tracksButton.setContentDescription("Audio and subtitles");
        tracksButton.setOnClickListener(v -> toggleTracksMenu());
        topRight.addView(tracksButton, gap());
        rotateButton = pill("Rotate", 0xCC333333);
        rotateButton.setContentDescription("Rotate player");
        rotateButton.setOnClickListener(v -> rotatePlayer());
        topRight.addView(rotateButton, gap());
        matchId = in.getStringExtra(EXTRA_MATCH_ID);
        if (matchId != null && !matchId.isEmpty()) {
            // ⓘ: the web app shows match info (after the player closes, or over it when it can)
            infoButton = pill("\u24D8", 0xCC333333);
            infoButton.setContentDescription("Match info");
            infoButton.setOnClickListener(v -> matchAction("matchInfo"));
            topRight.addView(infoButton, gap());
            String apiBase = in.getStringExtra(EXTRA_API_BASE);
            if (live && apiBase != null && !apiBase.isEmpty()) {
                liveFeed = new LiveFeed(handler, apiBase, in.getStringExtra(EXTRA_TOKEN), matchId, 1000L * in.getIntExtra(EXTRA_DELAY_SEC, 0));
                liveDrawer =
                    new LiveStatsDrawer(this, root, liveFeed, apiBase, in.getStringExtra(EXTRA_TOKEN), () -> matchPanel == null ? LiveTeams.NONE : matchPanel.teams(), "floating".equals(in.getStringExtra(EXTRA_PANEL_STYLE)));
                liveDrawer.onOpenChanged = this::updateFeedSpeed;
                // 403 / unknown match: the Live button goes
                liveFeed.addListener(() -> {
                    if (liveFeed.hidden) root.post(this::applyLayout);
                });
                liveButton = pill("Live", 0xCC333333);
                liveButton.setContentDescription("Live stats");
                liveButton.setOnClickListener(v -> {
                    matchAction("liveStats");
                    liveDrawer.open();
                });
                topRight.addView(liveButton, gap());
            }
        }
        tracksMenu = new android.widget.LinearLayout(this);
        tracksMenu.setOrientation(android.widget.LinearLayout.VERTICAL);
        tracksMenu.setPadding(dp(10), dp(10), dp(10), dp(10));
        tracksMenu.setBackgroundColor(0xF0202020);
        tracksScroll = new android.widget.ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int available = Math.max(dp(96), root.getHeight() - dp(84));
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST));
            }
        };
        tracksScroll.setFillViewport(false);
        tracksScroll.addView(tracksMenu);
        tracksScroll.setVisibility(View.GONE);
        FrameLayout.LayoutParams tracksLp = new FrameLayout.LayoutParams(dp(260), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        tracksLp.topMargin = dp(68);
        tracksLp.rightMargin = dp(24);
        root.addView(tracksScroll, tracksLp);
        // Mini player (Android 8+, where the device has picture-in-picture)
        if (supportsPip()) {
            pipButton = pill("\u29C9", 0xCC333333);
            pipButton.setContentDescription("Mini player");
            pipButton.setOnClickListener(v -> enterPip());
            topRight.addView(pipButton, gap());
        }
        // From kick-off for a live programme the web app knows the start of (catch-up of what is on now)
        if (live && programmeStart > 0 && channelId != null) {
            kickOffButton = pill("From kick-off", 0xCC333333);
            kickOffButton.setOnClickListener(v -> toggleKickOff());
            topRight.addView(kickOffButton, gap());
        }
        // The game's other channels, on a line of its own under the buttons (upright, that row is full)
        if (live && channelId != null && !alternates.isEmpty()) {
            final java.util.List<String[]> gameChannels = new java.util.ArrayList<>(alternates);
            gameChannels.add(new String[] {channelId, channelTitle == null || channelTitle.isEmpty() ? "First channel" : channelTitle});
            TextView othersButton = pill("Other channels", 0xCC333333);
            othersButton.setGravity(Gravity.CENTER);
            othersButton.setOnClickListener(v -> pickChannel(gameChannels));
            FrameLayout.LayoutParams ocp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            ocp.topMargin = dp(68);
            ocp.rightMargin = dp(24);
            root.addView(othersButton, root.indexOfChild(topRight) + 1, ocp); // (the Live drawer and the Tracks menu open over it)
            overlays.add(othersButton);
        }
        // Pre-game: a card bottom-left until the event starts; hides after 10 s, any tap brings it back
        String phase = in.getStringExtra(EXTRA_PHASE);
        startsAtMs = in.getLongExtra(EXTRA_STARTS_AT, 0L);
        String[] preIds = in.getStringArrayExtra(EXTRA_PRE_ALT_IDS);
        String[] preNames = in.getStringArrayExtra(EXTRA_PRE_ALT_NAMES);
        if (preIds != null) {
            for (int k = 0; k < preIds.length; k++) preChannels.add(new String[] {preIds[k], preNames != null && k < preNames.length ? preNames[k] : preIds[k]});
        } else {
            preChannels.addAll(alternates);
        }
        if ("pre".equals(phase) && startsAtMs > System.currentTimeMillis()) addPreGameCard(root);
        view.setControllerVisibilityListener(
            (PlayerView.ControllerVisibilityListener) visibility -> {
                if (isAutoMatchActive()) {
                    for (View o : overlays) o.setVisibility(View.GONE);
                    closeTracksMenu();
                    return;
                }
                for (View o : overlays) o.setVisibility(visibility);
                if (visibility != View.VISIBLE) closeTracksMenu();
                if (visibility == View.VISIBLE) showPreCard();
            }
        );
        centeredPlay = pill("▶", 0xCC333333);
        centeredPlay.setContentDescription("Play");
        centeredPlay.setGravity(Gravity.CENTER);
        centeredPlay.setMinWidth(dp(56));
        centeredPlay.setMinHeight(dp(56));
        centeredPlay.setVisibility(View.GONE);
        centeredPlay.setOnClickListener(v -> { if (player != null) player.play(); });
        root.addView(centeredPlay, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        pauseFlash = pill("Ⅱ", 0xCC333333);
        pauseFlash.setContentDescription("Paused");
        pauseFlash.setGravity(Gravity.CENTER);
        pauseFlash.setEnabled(false);
        pauseFlash.setClickable(false);
        pauseFlash.setFocusable(false);
        pauseFlash.setVisibility(View.GONE);
        root.addView(pauseFlash, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));

        String note = in.getStringExtra(EXTRA_NOTE);
        if (note != null && !note.isEmpty()) {
            noteView = new TextView(this);
            noteView.setText(note);
            noteView.setTextColor(Color.WHITE);
            noteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            noteView.setBackgroundColor(0xCC000000);
            noteView.setPadding(dp(14), dp(8), dp(14), dp(8));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = dp(72);
            root.addView(noteView, lp);
            handler.postDelayed(() -> noteView.setVisibility(View.GONE), NOTE_MS);
        }
        // Portrait: the panel below the video (match tabs, or the programme's details)
        String apiBaseForPanel = in.getStringExtra(EXTRA_API_BASE);
        boolean sport = matchId != null && !matchId.isEmpty() && apiBaseForPanel != null && !apiBaseForPanel.isEmpty();
        java.util.List<String[]> upNext = new java.util.ArrayList<>();
        String[] nextTitles = in.getStringArrayExtra(EXTRA_UP_NEXT_TITLES);
        long[] nextStarts = in.getLongArrayExtra(EXTRA_UP_NEXT_STARTS);
        for (int k = 0; nextTitles != null && k < nextTitles.length; k++) {
            long st = nextStarts != null && k < nextStarts.length ? nextStarts[k] : 0L;
            String at = st > 0 ? new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new java.util.Date(st * 1000L)) : "";
            upNext.add(new String[] {at, nextTitles[k]});
        }
        matchPanel =
            new MatchPanel(
                this,
                root,
                handler,
                panelHost,
                liveFeed,
                sport ? apiBaseForPanel : null,
                in.getStringExtra(EXTRA_TOKEN),
                sport ? matchId : null,
                channelTitle,
                in.getStringExtra(EXTRA_DESCRIPTION),
                upNext
            );
        // Alerts: fantasy scoring (NFL) and market flips; toasts on screen, notifications in the mini player
        if (sport && live) {
            boolean fantasyOn = in.getBooleanExtra(EXTRA_FANTASY_ALERTS, true);
            boolean flipOn = in.getBooleanExtra(EXTRA_FLIP_ALERTS, true);
            flipAlertsOn = flipOn;
            // Always on for a live match: moments flash the strip; fantasy and flips follow the user's settings
            liveAlerts = new LiveAlerts(handler, liveFeed, apiBaseForPanel, in.getStringExtra(EXTRA_TOKEN), matchId, fantasyOn, flipOn, alertSink);
            if (fantasyOn || flipOn) askForNotificationsOnce();
        }
        if (liveFeed != null) liveFeed.start();
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) root.post(this::applyLayout);
        });
        addOnPictureInPictureModeChangedListener(info -> onPipChanged(info.isInPictureInPictureMode()));
        if (supportsPip()) {
            androidx.core.content.ContextCompat.registerReceiver(this, pipReceiver, new android.content.IntentFilter(pipAction()), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
            pipReceiverOn = true;
        }
        setContentView(root);

        getOnBackPressedDispatcher().addCallback(
            this,
            new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    if (iptvSubs != null && iptvSubs.handleBackPressed()) return;
                    if (tracksScroll != null && tracksScroll.getVisibility() == View.VISIBLE) closeTracksMenu();
                    else if (liveDrawer != null && liveDrawer.isOpen()) liveDrawer.close();
                    else close("back", null);
                }
            }
        );

        if (live) {
            playLog = new PlayLog(android.os.SystemClock.elapsedRealtime());
        }
        iptvSubs =
            new IptvSubController(
                this,
                handler,
                openId,
                live,
                catchUpTarget,
                growing,
                in.getBooleanExtra(EXTRA_SUBTITLES_SUPPORTED, false),
                in.getBooleanExtra(EXTRA_AUTO_MATCH_SUPPORTED, false),
                in.getBooleanExtra(EXTRA_EXT_SUB_RESTORING, false),
                in.getLongExtra(EXTRA_START_OFFSET_MS, 0L)
            );
        player = buildPlayer();
        view.setPlayer(player);
        iptvSubs.onPlayerAttached(player, view);
        if (live) {
            handler.postDelayed(perfTick, PlayLog.BEAT_MS);
        }
        applyLanguagePrefs(in);
        if (live) {
            view.setShowFastForwardButton(false);
            view.setShowRewindButton(false);
        } else {
            // Films, episodes, recordings: the default controller's seek bar plus -10 s / +30 s
            view.setShowFastForwardButton(true);
            view.setShowRewindButton(true);
        }
        if (growing) addLiveButton(root);
        updatePip();

        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(url));
        String type = mimeFor(url, mime);
        if (!live) {
            // Seeks land on the nearest keyframe: one range request instead of decoding forward to the exact frame
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
            // Indexed files (MP4 recordings, MKV/MP4 films) show the picture under the finger while dragging the bar.
            // MPEG-TS can only seek by binary search over HTTP, so there the bar seeks once, on release.
            boolean ts = MimeTypes.VIDEO_MP2T.equals(type);
            view.setTimeBarScrubbingEnabled(!ts && !growing);
        }
        if (type != null) b.setMimeType(type);
        item = b.build();
        if (live && !fromKickOff) stallPolicy.markOpenInFlight();
        if (resumeMs > 0 && !live) player.setMediaItem(item, resumeMs);
        else player.setMediaItem(item);
        player.setPlayWhenReady(true);
        player.prepare();
        iptvSubs.notifyReady();
        if (!live) handler.postDelayed(progressTick, PROGRESS_MS);
        if (live || catchUpTarget) handler.postDelayed(stallTick, 1_000);
    }

    private final AnalyticsListener analyticsListener =
        new AnalyticsListener() {
            @Override
            public void onVideoDecoderInitialized(AnalyticsListener.EventTime time, String name, long at, long took) {
                videoDecoder = name;
                note("decoder " + name + " swFallback=" + avcPolicy.isSwFallbackActive());
            }

            @Override
            public void onVideoDisabled(AnalyticsListener.EventTime time, androidx.media3.exoplayer.DecoderCounters counters) {
                if (playLog != null) {
                    playLog.retired(android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis(), counters, counts(counters));
                }
            }

            @Override
            public void onVideoInputFormatChanged(
                AnalyticsListener.EventTime time,
                Format format,
                androidx.media3.exoplayer.DecoderReuseEvaluation reuse
            ) {
                note(
                    "format " + format.width + "x" + format.height + " codecs=" + format.codecs + " fps=" + format.frameRate
                        + " refresh=" + getWindowManager().getDefaultDisplay().getRefreshRate()
                );
            }
        };

    /** Builds ExoPlayer with H.264 1.0x TS framing and live-only SW AVC fallback selector. */
    private ExoPlayer buildPlayer() {
        DefaultHttpDataSource.Factory http =
            new DefaultHttpDataSource.Factory()
                .setUserAgent("Jellytip-phone")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(20_000);
        DefaultExtractorsFactory extractors =
            new DefaultExtractorsFactory()
                .setTsExtractorFlags(LiveAvcPolicy.TS_EXTRACTOR_FLAGS)
                .setTsExtractorTimestampSearchBytes(1500 * 188);
        // Platform decoders first (with optional live H.264 SW fallback); FFmpeg audio for AC-3/E-AC-3/DTS/MP2
        final boolean preferSwForLiveAvc = avcPolicy.shouldPreferSoftwareAvc(live, fromKickOff, MimeTypes.VIDEO_H264);
        playerSwAvc = preferSwForLiveAvc;
        DefaultRenderersFactory renderers =
            new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector(
                    (mimeType, requiresSecureDecoder, requiresTunnelingDecoder) ->
                        LiveAvcPolicy.orderDecoders(
                            MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder),
                            info -> info.name,
                            avcPolicy.shouldPreferSoftwareAvc(live, fromKickOff, mimeType)
                        )
                );
        // Live: smooth over a provider clock that restarts or jumps mid-stream (the picture flashed back and forth)
        androidx.media3.datasource.DataSource.Factory media = http;
        if (live) media = () -> new RetimingDataSource(http.createDataSource(), () -> !fromKickOff && !growing, () -> handler.post(this::reportClockJump), rxBytes);
        ExoPlayer built =
            new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(media, extractors))
                .setSeekBackIncrementMs(SEEK_BACK_MS)
                .setSeekForwardIncrementMs(SEEK_FORWARD_MS)
                .setLoadControl(
                    live
                        ? new DefaultLoadControl.Builder()
                            .setBufferDurationsMs(
                                DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                                DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
                                DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
                                LIVE_REBUFFER_MS
                            )
                            .build()
                        : new DefaultLoadControl()
                )
                .build();
        built.addAnalyticsListener(analyticsListener);
        built.addListener(listener);
        if (live && playLog != null) {
            PlayLog log = playLog;
            built.setVideoFrameMetadataListener((ptsUs, releaseNs, format, mediaFormat) -> log.frame(ptsUs, releaseNs));
        }
        return built;
    }

    /** Logs the outgoing video decoder's final counters before removing analyticsListener / releasing ExoPlayer. */
    private void retireVideoDecoder() {
        if (playLog == null || player == null) return;
        androidx.media3.exoplayer.DecoderCounters c = player.getVideoDecoderCounters();
        if (c != null) {
            playLog.retired(android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis(), c, counts(c));
        }
    }

    /** Releases the current ExoPlayer (and its MediaCodec instance) and attaches a fresh one with the current codec policy. */
    private void rebuildPlayer(TrackSelectionParameters keepTracks) {
        if (iptvSubs != null) iptvSubs.detachPlayer();
        if (view != null) view.setPlayer(null);
        if (player != null) {
            retireVideoDecoder();
            player.removeListener(listener);
            player.removeAnalyticsListener(analyticsListener);
            player.release();
            player = null;
        }
        videoDecoder = "none";
        player = buildPlayer();
        if (keepTracks != null) {
            player.setTrackSelectionParameters(keepTracks.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build());
        }
        if (view != null) view.setPlayer(player);
        if (iptvSubs != null) iptvSubs.onPlayerAttached(player, view);
    }

    private void toggleTracksMenu() {
        if (tracksScroll == null || inPip() || (iptvSubs != null && iptvSubs.isAutoMatchActive())) return;
        if (tracksScroll.getVisibility() == View.VISIBLE) { closeTracksMenu(); return; }
        rebuildTracksMenu();
        tracksControllerTimeout = view.getControllerShowTimeoutMs();
        view.setControllerShowTimeoutMs(0);
        tracksScroll.setVisibility(View.VISIBLE);
        tracksScroll.bringToFront();
        view.showController();
    }

    private void closeTracksMenu() {
        if (tracksScroll != null && tracksScroll.getVisibility() == View.VISIBLE) {
            tracksScroll.setVisibility(View.GONE);
            view.setControllerShowTimeoutMs(tracksControllerTimeout);
        }
    }

    private void rebuildTracksMenu() {
        if (tracksMenu == null || player == null) return;
        tracksMenu.removeAllViews();
        Tracks tracks = player.getCurrentTracks();
        boolean anyAudio = addTrackChoices(tracks, C.TRACK_TYPE_AUDIO, "Audio");
        addTrackMessage("Subtitles");
        boolean anyText = iptvSubs.buildSubtitleMenu(tracksMenu, tracks, player.getTrackSelectionParameters());
        if (!anyAudio && !anyText && !iptvSubs.isSupported()) addTrackMessage("No selectable tracks available yet.");
    }

    /** Called by PlayerPlugin.setSubtitles on the UI thread. */
    void setExternalSubtitles(
        String subId,
        String label,
        boolean active,
        boolean restoring,
        boolean hasShift,
        long shiftMs,
        boolean busy,
        boolean unavailable,
        boolean autoMatchUnavailable,
        List<IptvSubCues.TimedCue> cues
    ) {
        if (iptvSubs != null) {
            iptvSubs.applyState(subId, label, active, restoring, hasShift, shiftMs, busy, unavailable, autoMatchUnavailable, cues);
        }
    }

    // Called by PlayerPlugin.setAutoMatch on the UI thread.
    void setSubAutoMatch(
        String phase,
        double progress,
        String etaText,
        boolean canCancel,
        boolean cancelling,
        String url,
        String mime,
        long startOffsetMs,
        String error
    ) {
        if (iptvSubs != null) {
            iptvSubs.applyAutoMatch(phase, progress, etaText, canCancel, cancelling, url, mime, startOffsetMs, error);
        }
    }

    boolean isInPipMode() {
        return inPip();
    }

    private boolean isAutoMatchActive() {
        return iptvSubs != null && iptvSubs.isAutoMatchActive();
    }

    boolean hasSavedMediaItem() {
        return item != null;
    }

    FrameLayout getOverlayRoot() {
        return root;
    }

    // Saves playback state and synchronously releases ExoPlayer (closing the HTTP stream) while keeping the last frame.
    void suspendForAutoMatch(IptvSubController.SavedPlayback saved) {
        // Supersede any pending delayed reconnect/reload lambdas and cancel repeating player jobs.
        recoveryGen++;
        reloadPending = false;
        pending.clear();
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(skipTick);
        handler.removeCallbacks(hidePauseFlash);
        handler.removeCallbacks(stallTick);
        handler.removeCallbacks(perfTick);
        hideSkip();
        closeTracksMenu();
        if (centeredPlay != null) centeredPlay.setVisibility(View.GONE);
        if (pauseFlash != null) pauseFlash.setVisibility(View.GONE);
        if (spinner != null) spinner.setVisibility(View.GONE);
        for (View o : overlays) o.setVisibility(View.GONE);
        if (view != null) {
            view.hideController();
            view.setUseController(false);
        }
        if (player != null) {
            saved.positionMs = Math.max(0L, player.getCurrentPosition());
            long d = player.getDuration();
            saved.durationMs = d == C.TIME_UNSET ? 0L : d;
            saved.playWhenReady = player.getPlayWhenReady();
            saved.trackParams = player.getTrackSelectionParameters();
            saved.playbackParams = player.getPlaybackParameters();
            saved.volume = player.getVolume();
        }
        if (view != null) view.setPlayer(null);
        release();
        updatePip();
    }

    // Rebuilds ExoPlayer and resumes from the saved playback state after server canReopen + reopenAfterMs.
    void reopenAfterAutoMatch(String newUrl, String newMime, long newStartOffsetMs, IptvSubController.SavedPlayback saved) {
        if (closing) return;
        if (iptvSubs != null) iptvSubs.setStartOffsetMs(newStartOffsetMs);
        player = buildPlayer();
        if (!live) {
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        }
        if (saved.trackParams != null) {
            player.setTrackSelectionParameters(saved.trackParams);
        }
        if (saved.playbackParams != null) {
            player.setPlaybackParameters(saved.playbackParams);
        }
        player.setVolume(saved.volume);
        if (view != null) {
            view.setPlayer(player);
            view.setUseController(true);
        }
        if (iptvSubs != null) iptvSubs.onPlayerAttached(player, view);
        if (newUrl != null && !newUrl.isEmpty()) {
            MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(newUrl));
            String type = mimeFor(newUrl, newMime);
            if (type != null) b.setMimeType(type);
            item = b.build();
        }
        long seekMs = Math.max(0L, saved.positionMs - Math.max(0L, newStartOffsetMs));
        if (item != null) {
            if (seekMs > 0L && !live) player.setMediaItem(item, seekMs);
            else player.setMediaItem(item);
            player.setPlayWhenReady(saved.playWhenReady);
            player.prepare();
        }
        updateCenteredPlay();
        updatePip();
        if (!live) handler.postDelayed(progressTick, PROGRESS_MS);
        if (!skipSegs.isEmpty()) handler.post(skipTick);
    }

    void closeFromAutoMatchError(String message) {
        String text = message != null && !message.isEmpty() ? message : AutoMatchPolicy.TRY_AGAIN_ERROR;
        close("error", null, text, "AUTO_MATCH_FAILED");
    }

    void closeFromAutoMatchBack() {
        close("back", null);
    }

    /** Called by PlayerPlugin.subtitleSearchResults on the UI thread. */
    void setSubtitleSearchResults(
        int seq,
        String language,
        List<IptvSubController.LangChoice> languages,
        String status,
        List<IptvSubController.SearchItem> results,
        String error,
        boolean unavailable
    ) {
        if (iptvSubs != null) {
            iptvSubs.applySearchResults(seq, language, languages, status, results, error, unavailable);
        }
    }

    void markLanguagePrefsDone() {
        langDone = true;
    }

    boolean isAlwaysSubsOn() {
        return alwaysSubsOn;
    }

    boolean hasSubtitleLangs() {
        return subLangs != null && subLangs.length > 0;
    }

    void restoreOwnSubtitlesAfterFailedRestore(boolean applyAlwaysSubs, boolean checkForeignAudio) {
        if (player == null) return;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        if (applyAlwaysSubs && subLangs != null && subLangs.length > 0) {
            b.setPreferredTextLanguages(subLangs);
            langDone = true;
        }
        player.setTrackSelectionParameters(b.build());
        if (checkForeignAudio) {
            foreignAudioSubtitles(player.getCurrentTracks());
        }
    }

    /** Called by PlayerPlugin.setSubtitles on the UI thread when an oversized subtitle file is refused. */
    void refuseExternalSubtitles(String message) {
        if (iptvSubs != null) {
            iptvSubs.onSubtitleRefused(message);
        }
    }

    void closeTracksMenuForSubtitles() {
        closeTracksMenu();
    }

    void onSubtitleMenuStateChanged() {
        if (tracksScroll != null && tracksScroll.getVisibility() == View.VISIBLE) {
            rebuildTracksMenu();
        }
    }

    TextView createMenuPill(String text, int background) {
        return pill(text, background);
    }

    TextView createMenuLabel(String message) {
        TextView label = new TextView(this);
        label.setText(message);
        label.setTextColor(Color.WHITE);
        label.setPadding(dp(12), dp(7), dp(12), dp(7));
        return label;
    }

    private boolean addTrackChoices(Tracks tracks, int type, String heading) {
        if (heading != null) addTrackMessage(heading);
        boolean found = false;
        int sequence = 0;
        Set<String> usedNames = new HashSet<>();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                found = true;
                Format format = group.getTrackFormat(i);
                sequence++;
                String language = format.language != null && !format.language.isEmpty() && !"und".equals(format.language)
                    ? Locale.forLanguageTag(format.language).getDisplayLanguage(Locale.getDefault()) : "";
                String name = format.label != null && !format.label.isEmpty() ? format.label :
                    !language.isEmpty() ? language : "Track " + sequence;
                if (format.channelCount > 0) name += " · " + format.channelCount + " ch";
                if (format.bitrate > 0) name += " · " + (format.bitrate / 1000) + " kb/s";
                if (!usedNames.add(name)) name += " · Track " + sequence;
                TextView choice = pill(name + (group.isTrackSelected(i) ? " ✓" : ""), 0xCC333333);
                final int index = i;
                choice.setOnClickListener(v -> {
                    TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
                    b.clearOverridesOfType(type);
                    b.setTrackTypeDisabled(type, false);
                    b.addOverride(new TrackSelectionOverride(group.getMediaTrackGroup(), index));
                    langDone = true;
                    player.setTrackSelectionParameters(b.build());
                    rebuildTracksMenu();
                });
                tracksMenu.addView(choice);
            }
        }
        if (!found) addTrackMessage("No selectable " + (type == C.TRACK_TYPE_TEXT ? "subtitle" : "audio") + " tracks.");
        return found;
    }

    private void addTrackMessage(String message) {
        TextView label = new TextView(this);
        label.setText(message);
        label.setTextColor(Color.WHITE);
        label.setPadding(dp(12), dp(7), dp(12), dp(7));
        tracksMenu.addView(label);
    }

    private final Player.Listener listener =
        new Player.Listener() {
            @Override
            public void onTracksChanged(@NonNull Tracks tracks) {
                if (tracksScroll != null && tracksScroll.getVisibility() == View.VISIBLE) rebuildTracksMenu();
                foreignAudioSubtitles(tracks);
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (centeredPlay == null || player == null) return;
                updateCenteredPlay();
                boolean readyPause = !isPlaying && !player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_READY;
                if (readyPause && wasPlaying && !inPip()) {
                    handler.removeCallbacks(hidePauseFlash);
                    pauseFlash.setVisibility(View.VISIBLE);
                    centeredPlay.setVisibility(View.GONE);
                    handler.postDelayed(hidePauseFlash, 500);
                } else if (isPlaying) {
                    handler.removeCallbacks(hidePauseFlash);
                    pauseFlash.setVisibility(View.GONE);
                    updateCenteredPlay();
                }
                wasPlaying = isPlaying;
            }
            @Override
            public void onMediaItemTransition(MediaItem next, int reason) {
                if (playLog != null) playLog.newLink(android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis());
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (playLog != null) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (state == Player.STATE_BUFFERING) playLog.buffering(now);
                    else if (state == Player.STATE_READY) playLog.ready(now, System.currentTimeMillis());
                }
                spinner.setVisibility(state == Player.STATE_BUFFERING || state == Player.STATE_IDLE ? View.VISIBLE : View.GONE);
                updateCenteredPlay();
                if (state == Player.STATE_READY) {
                    reconnects = 0;
                    stallPolicy.markReady();
                    if (toLiveEdge) {
                        toLiveEdge = false;
                        long d = player.getDuration();
                        if (d != C.TIME_UNSET && d > LIVE_EDGE_MS) player.seekTo(d - LIVE_EDGE_MS);
                    }
                }
                // A growing recording "ends" at what was recorded when it opened: reload to pick up the rest
                if (state == Player.STATE_ENDED && growing && !closing && player.getDuration() > endedAt) {
                    endedAt = player.getDuration();
                    jumpToLive();
                }
                // From kick-off caught up (the catch-up ends where the button was pressed): back to live
                else if (state == Player.STATE_ENDED && live && fromKickOff && !closing) {
                    if (player.getCurrentPosition() < KICKOFF_PLAYED_MS) kickOffFailed("ended at once");
                    else backToLiveAfterKickOff("Back to live");
                }
                else if (state == Player.STATE_ENDED && !live) close("ended", null);
                // A live stream has no end: the relay or provider dropped it, and the last frame would sit there for good
                else if (state == Player.STATE_ENDED && live && !fromKickOff && !growing && !closing) reloadLive("stream ended");
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                onError(error);
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                note(playWhenReady ? "resumed" : "paused");
                updateCenteredPlay();
                updatePip();
            }
        };

    /**
     * "Live" for a recording still being written: the file's length is fixed when it is opened, so reload it and seek
     * near the new end.
     */
    private void jumpToLive() {
        if (player == null || closing) return;
        toLiveEdge = true;
        player.setMediaItem(item);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    private void addLiveButton(FrameLayout root) {
        TextView liveButton = new TextView(this);
        liveButton.setText("● Live");
        liveButton.setTextColor(Color.WHITE);
        liveButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        liveButton.setBackgroundColor(0xCCB3261E);
        liveButton.setPadding(dp(14), dp(8), dp(14), dp(8));
        liveButton.setOnClickListener(v -> jumpToLive());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.topMargin = dp(16);
        lp.rightMargin = dp(24);
        root.addView(liveButton, lp);
        overlays.add(liveButton);
    }

    private void onError(PlaybackException error) {
        HttpDataSource.InvalidResponseCodeException http = httpError(error);
        JSObject ev = errorDetails(error, http);
        ev.put("reconnects", reconnects);
        PlayerPlugin p = PlayerPlugin.current;
        if (p != null) p.emit("playerError", ev);
        if (stuckCard != null) return; // waiting for his tap: an error from the stopped source changes nothing
        boolean recovering = live && !fromKickOff && (liveReloads > 0 || stallReloads > 0 || reconnects > 0 || avcPolicy.isSwFallbackActive());
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition();
            player.prepare();
            return;
        }
        // The link ran out while reloading (4 h): ask for a fresh one for this channel, which is refused if another screen has it
        if (recovering && liveReloads < MAX_LIVE_RELOADS && http != null && http.responseCode == 403) {
            liveReloads++;
            backToLiveAfterKickOff("Reconnected");
            return;
        }
        // A reload refused because this stream was replaced or the account is taken: never fail over and steal it back
        if (recovering && http != null && (http.responseCode == 409 || http.responseCode == 410)) {
            close("error", error);
            return;
        }
        // A stall or dropped connection on a link that is still good: reconnect (live picks up at the edge)
        boolean network =
            http == null &&
            (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED);
        if (network && reconnects < MAX_RECONNECTS) {
            reconnects++;
            long at = player.getCurrentPosition();
            final MediaItem was = item;
            final int gen = ++recoveryGen; // supersedes a reload still waiting to run (and the other way round)
            reloadPending = false;
            handler.postDelayed(
                () -> {
                    if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive()) || stuckCard != null || item != was || gen != recoveryGen) return; // (another channel, auto-match, or recovery took over meanwhile: leave it be)
                    if (live) {
                        rxQuiet.reset();
                        stallPolicy.markOpenInFlight();
                        player.setMediaItem(item);
                    }
                    else player.setMediaItem(item, at);
                    player.prepare();
                },
                Math.min(8_000, 1_000L * reconnects)
            );
            return;
        }
        // From kick-off that broke: back to the live channel with an honest note, not a closed player
        if (live && fromKickOff) {
            kickOffFailed("error " + error.getErrorCodeName());
            return;
        }
        // After any same-link recovery: never another channel (a second reconnect on the one connection); say so and let him tap
        if (recovering) {
            showStuck("error " + error.getErrorCodeName());
            return;
        }
        // Live, first failure on this channel: a fatal error moves to the event's next channel before giving up
        if (live && !fromKickOff && failover("error " + error.getErrorCodeName())) return;
        close("error", error);
    }

    /** Live and meant to play but buffering for 12 s: the same as a fatal error (failover). */
    private final Runnable stallTick =
        new Runnable() {
            @Override
            public void run() {
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
                if (stuckCard != null) { // waiting for a tap: no automatic recovery meanwhile
                    handler.postDelayed(this, 1_000);
                    return;
                }
                boolean stalled = player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_BUFFERING;
                long now = android.os.SystemClock.elapsedRealtime();
                long quietMs = rxQuiet.quietMs(rxBytes.get(), now);
                watchPicture(now);
                if (!stalled) {
                    stalledSince = 0;
                    // "Playing" but the position doesn't move: a frozen picture with no spinner
                    long pos = player.getCurrentPosition();
                    if (!live || !player.isPlaying() || fromKickOff || pos != frozenPos) {
                        frozenPos = pos;
                        frozenSince = now;
                    } else if (now - frozenSince >= STALL_MS) {
                        frozenSince = now;
                        reloadLive("frozen");
                    }
                    // An end that came while another link was being asked for, and that request was refused
                    if (live && !fromKickOff && !growing && player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_ENDED && now - lastLiveReload > 20_000) {
                        reloadLive("stream ended");
                    }
                } else if (stalledSince == 0) {
                    stalledSince = now;
                    frozenPos = -1;
                } else if (now - stalledSince >= STALL_MS && catchUpTarget) {
                    // Catch-up opened by the web buffering for 12 s: close as an error; the web goes back to live with the note
                    close("error", null);
                    return;
                } else if (now - stalledSince >= STALL_MS && fromKickOff) {
                    // From kick-off buffering for 12 s (a dead archive): back to live, not an endless spinner
                    stalledSince = now;
                    kickOffFailed("stalled 12 s");
                } else if (stallPolicy.shouldReconnect(live, fromKickOff, relayed(), now - stalledSince, quietMs)) {
                    long stalledMs = now - stalledSince;
                    boolean wasOpen = stallPolicy.isOpenInFlight();
                    stalledSince = now;
                    // Never another channel: on a one-connection account that is a second reconnect and not what he chose.
                    // Reload this one (the live edge) a few times, then say so and let him tap.
                    if (reconnects < MAX_RECONNECTS && stallReloads < MAX_STALL_RELOADS) {
                        reconnects++;
                        stallReloads++;
                        recoveryGen++; // any delayed reload or reconnect is superseded by this one
                        reloadPending = false;
                        emitEvent(
                            "failover",
                            "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"stall reconnect openInFlight=" + wasOpen
                                + " stalledMs=" + stalledMs + " quietMs=" + quietMs + stats() + "\"}"
                        );
                        rxQuiet.reset();
                        stallPolicy.markOpenInFlight();
                        player.setMediaItem(item);
                        player.prepare();
                        player.setPlayWhenReady(true);
                    } else {
                        showStuck("stalled");
                    }
                }
                handler.postDelayed(this, 1_000);
            }
        };

    private final Runnable perfTick =
        new Runnable() {
            @Override
            public void run() {
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
                long now = android.os.SystemClock.elapsedRealtime();
                if (playLog.beat(now, player.getTotalBufferedDuration())) perfWindow(now);
                if (playLog.full()) sendPerf();
                handler.postDelayed(this, PlayLog.BEAT_MS);
            }
        };

    private void perfWindow(long now) {
        androidx.media3.exoplayer.DecoderCounters c = player.getVideoDecoderCounters();
        long[] counts = c == null ? null : counts(c);
        int maxRun = c == null ? 0 : c.maxConsecutiveDroppedBufferCount;
        playLog.window(now, System.currentTimeMillis(), c, counts, maxRun, rxBytes.get(), player.getCurrentPosition());
    }

    /** In PlayLog.COUNTERS order. */
    private static long[] counts(androidx.media3.exoplayer.DecoderCounters c) {
        c.ensureUpdated();
        return new long[] {
            c.renderedOutputBufferCount, c.queuedInputBufferCount, c.droppedBufferCount, c.droppedInputBufferCount,
            c.droppedToKeyframeCount, c.skippedOutputBufferCount, c.skippedInputBufferCount
        };
    }

    private void note(String text) {
        if (playLog != null) playLog.add(android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis(), text);
    }

    private void sendPerf() {
        PlayerPlugin p = PlayerPlugin.current;
        String lines = playLog == null ? null : playLog.drain();
        if (p == null || lines == null) return;
        JSObject o = new JSObject();
        o.put("from", channelId);
        o.put("to", channelId);
        o.put("why", lines);
        p.emit("failover", o);
    }

    /** Live: sound going on over a stopped picture. Report what the decoder was doing, then reload. */
    private void watchPicture(long now) {
        androidx.media3.exoplayer.DecoderCounters c = player.getVideoDecoderCounters();
        androidx.media3.common.Format video = player.getVideoFormat();
        boolean expected = live && !fromKickOff && pending.isEmpty() && player.isPlaying() && video != null && c != null && relayed();
        int rendered = 0;
        if (c != null) {
            c.ensureUpdated();
            rendered = c.renderedOutputBufferCount;
        }
        int dropped = c == null ? 0 : c.droppedBufferCount;
        boolean storm = dropWatch.storm(expected, rendered, dropped, now);
        boolean frozen = pictureWatch.frozen(expected, rendered, now);
        if (storm && !frozen) {
            if (lastRecoveryAction == 0 || now - lastRecoveryAction >= RECOVERY_GAP_MS) {
                lastRecoveryAction = now;
                if (avcPolicy.decideLiveRecovery(live, fromKickOff, relayed(), channelId, video.sampleMimeType, video.codecs, videoDecoder) == LiveAvcPolicy.RecoveryAction.ESCALATE_SW_AVC) {
                    switchToSwAvc("drop storm");
                } else {
                    reloadLive("drop storm");
                }
            }
            return;
        }
        if (!frozen) return;
        String why = "picture frozen video=" + video.width + "x" + video.height;
        if (avcPolicy.decideLiveRecovery(live, fromKickOff, relayed(), channelId, video.sampleMimeType, video.codecs, videoDecoder) == LiveAvcPolicy.RecoveryAction.ESCALATE_SW_AVC) {
            lastRecoveryAction = now;
            switchToSwAvc(why);
            return;
        }
        reloadLive(why);
    }

    /**
     * One-shot escalation for live H.264 on a hardware AVC decoder (e.g. Exynos) that froze or hit a drop storm:
     * releases the HW codec and rebuilds ExoPlayer preferring c2.android.avc.decoder for the active channel.
     */
    private void switchToSwAvc(String why) {
        if (player == null || closing || !pending.isEmpty() || stuckCard != null || item == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        avcPolicy.activateSwFallback(channelId);
        recoveryGen++; // supersedes any delayed reload or reconnect
        reloadPending = false;
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"sw avc fallback " + why + stats() + "\"}");
        dropWatch.reset();
        rxQuiet.reset();
        stallPolicy.markOpenInFlight();
        pictureWatch.expectMoving(now);
        TrackSelectionParameters keepTracks = player.getTrackSelectionParameters();
        rebuildPlayer(keepTracks);
        sendPerf();
        if (playLog != null) playLog.newLink(now, System.currentTimeMillis());
        player.setMediaItem(item);
        player.setPlayWhenReady(true);
        player.prepare();
    }

    /** The reloads are used up: say so and wait for a tap (it asks for a fresh link, since the old one may be dead). */
    private void showStuck(String why) {
        if (closing || stuckCard != null) return;
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"stuck card " + why + stats() + "\"}");
        sendPerf();
        if (player != null) player.stop(); // let go of the stream (and so the provider's one connection) until he taps
        spinner.setVisibility(View.GONE);
        android.widget.LinearLayout card = new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackgroundColor(0xCC000000);
        card.setPadding(dp(24), dp(20), dp(24), dp(20));
        TextView msg = new TextView(this);
        msg.setText("Stream stuck");
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        msg.setGravity(Gravity.CENTER);
        card.addView(msg);
        TextView retry = pill("Tap to retry", 0xFF2E7D32);
        retry.setGravity(Gravity.CENTER);
        retry.setOnClickListener(v -> retryStuck());
        android.widget.LinearLayout.LayoutParams rlp = new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        card.addView(retry, rlp);
        stuckCard = card;
        if (isInPictureInPictureMode()) card.setVisibility(View.GONE);
        updatePip();
        root.addView(card, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private void clearStuck() {
        if (stuckCard != null && root != null) root.removeView(stuckCard);
        stuckCard = null;
    }

    private void retryStuck() {
        clearStuck();
        // Reset SW AVC fallback so user-initiated Retry gets a clean attempt back on HW (switchTo rebuilds if playerSwAvc is true)
        avcPolicy.reset();
        lastRecoveryAction = 0;
        liveReloads = 0;
        stallReloads = 0;
        reconnects = 0;
        stalledSince = 0;
        spinner.setVisibility(View.VISIBLE);
        backToLiveAfterKickOff("Reconnected");
    }

    /** What the picture decoder has been doing, for the debug report. Counts start again with each new decoder. */
    private String stats() {
        if (player == null) return "";
        androidx.media3.exoplayer.DecoderCounters c = player.getVideoDecoderCounters();
        String counts = "";
        if (c != null) {
            c.ensureUpdated();
            counts = " rendered=" + c.renderedOutputBufferCount + " queued=" + c.queuedInputBufferCount
                + " qRatio=" + LiveAvcPolicy.formatQueueRatio(c.renderedOutputBufferCount, c.queuedInputBufferCount)
                + " dropped=" + c.droppedBufferCount + " skipped=" + c.skippedOutputBufferCount;
        }
        return " decoder=" + videoDecoder + " swFallback=" + avcPolicy.isSwFallbackActive() + counts + " buffered=" + player.getTotalBufferedDuration() + "ms";
    }

    /** The provider's clock jumped and was smoothed over: tell the web app, at most every 5 minutes. */
    private void reportClockJump() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (closing || (lastClockReport != 0 && now - lastClockReport < 5 * 60_000)) return;
        lastClockReport = now;
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"clock jump smoothed\"}");
    }

    /** The stream comes through our server, not straight from the provider. */
    private boolean relayed() {
        android.net.Uri uri = item == null || item.localConfiguration == null ? null : item.localConfiguration.uri;
        return uri != null && uri.getPath() != null && uri.getPath().contains("/v1/iptv/s/");
    }

    /** Open the same live link again (it picks up at the edge), a few times, then another channel or an error. */
    private void reloadLive(String why) {
        if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive()) || !pending.isEmpty() || stuckCard != null) return; // a new link is already on its way, or the stuck card is up
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastLiveReload > LIVE_RELOAD_WINDOW_MS || !java.util.Objects.equals(channelId, reloadChannel)) liveReloads = 0;
        reloadChannel = channelId;
        lastLiveReload = now;
        String detail = why + " state=" + player.getPlaybackState() + " pos=" + player.getCurrentPosition() / 1000 + "s reload=" + (liveReloads + 1) + stats();
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"" + detail + "\"}");
        sendPerf();
        if (reloadPending) return; // one at a time: the next freeze report waits for this reload to run
        reloadPending = true;
        // Direct (the provider's own address): nothing arbitrates the one connection, so reopening could cut off another screen
        if (!relayed()) {
            close("error", null);
            return;
        }
        if (liveReloads >= MAX_LIVE_RELOADS) {
            showStuck(why);
            return;
        }
        liveReloads++;
        final MediaItem was = item;
        final int gen = ++recoveryGen;
        handler.postDelayed(
            () -> {
                if (gen == recoveryGen) reloadPending = false; // (a superseded reload leaves the flag to whatever replaced it)
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive()) || item != was || stuckCard != null || gen != recoveryGen) return;
                if (why.startsWith("picture frozen") || why.startsWith("drop storm")) { // (a picture that was moving owes moving video; a still slate after a plain stream end does not)
                    pictureWatch.expectMoving(android.os.SystemClock.elapsedRealtime());
                }
                rxQuiet.reset();
                stallPolicy.markOpenInFlight();
                player.setMediaItem(item);
                player.prepare();
            },
            Math.min(8_000, 1_000L * liveReloads)
        );
    }

    /**
     * Ask the web app for a stream link ("needUrl" event, answered by JellytipPlayer.provideUrl). [reason] is
     * failover | kickoff | live. No answer in 15 s = error.
     */
    private void requestUrl(String reason, String forChannel, long start, long stop, UrlCallback cb) {
        if (!AutoMatchPolicy.shouldAllowStreamOpen(closing, isAutoMatchActive())) {
            cb.onUrl(null, null, "auto-match active");
            return;
        }
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) {
            cb.onUrl(null, null, "no web app");
            return;
        }
        int id = ++requestSeq;
        pending.put(id, cb);
        JSObject o = new JSObject();
        o.put("requestId", id);
        o.put("reason", reason);
        o.put("channelId", forChannel);
        if (start > 0) {
            o.put("start", start);
            o.put("stop", stop);
        }
        p.emit("needUrl", o);
        handler.postDelayed(
            () -> {
                UrlCallback left = pending.remove(id);
                if (left != null && AutoMatchPolicy.shouldAllowStreamOpen(closing, isAutoMatchActive())) left.onUrl(null, null, "timeout");
            },
            URL_TIMEOUT_MS
        );
    }

    /** From PlayerPlugin.provideUrl (main thread). */
    void onProvidedUrl(int requestId, String url, String mime, String error) {
        UrlCallback cb = pending.remove(requestId);
        if (cb != null && AutoMatchPolicy.shouldAllowStreamOpen(closing, isAutoMatchActive())) cb.onUrl(url, mime, error);
    }

    /** Play another link in place (failover, kick-off, back to live). */
    private void switchTo(String url, String mime, boolean seekable) {
        if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
        closeTracksMenu();
        TrackSelectionParameters.Builder tracks = player.getTrackSelectionParameters().buildUpon();
        tracks.clearOverridesOfType(C.TRACK_TYPE_AUDIO);
        tracks.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        tracks.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        tracks.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false);
        avcPolicy.onChannelChanged(channelId);
        if (avcPolicy.needsPlayerRebuild(live, fromKickOff, playerSwAvc)) {
            rebuildPlayer(tracks.build());
        } else {
            player.setTrackSelectionParameters(tracks.build());
        }
        lastRecoveryAction = 0;
        reloadPending = false;
        if (!java.util.Objects.equals(recoveryChannel, channelId)) { // a genuinely different channel (failover or in-place switch): its own budget
            recoveryChannel = channelId;
            stallReloads = 0;
            liveReloads = 0;
        }
        recoveryGen++; // whatever recovery was waiting to run belongs to the old link
        pictureWatch.reset(); // (a new link: its picture owes nothing from the old one; a slate on the next channel is not a freeze)
        dropWatch.reset();
        rxQuiet.reset();
        if (live && !fromKickOff) stallPolicy.markOpenInFlight();
        else stallPolicy.markReady();
        clearStuck();
        // another channel / link: its audio may differ, so the foreign-audio subtitle rule looks again (and its subtitles go)
        langDone = audioLangs.length == 0 || alwaysSubsOn;
        if (!alwaysSubsOn) player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setPreferredTextLanguages(defaultTextLangs).build());
        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(url));
        String type = mimeFor(url, mime);
        if (type != null) b.setMimeType(type);
        item = b.build();
        reconnects = 0;
        stalledSince = 0;
        player.setMediaItem(item);
        player.prepare();
        player.setPlayWhenReady(true);
        view.setShowRewindButton(seekable);
        view.setShowFastForwardButton(seekable);
    }

    /** Next untried alternate of the event; false = none left. */
    private boolean failover(String why) {
        String[] next = null;
        for (String[] a : alternates) {
            if (!tried.contains(a[0])) {
                next = a;
                break;
            }
        }
        if (next == null) return false;
        final String[] alt = next;
        sendPerf();
        tried.add(alt[0]);
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + alt[0] + "\",\"why\":\"" + why + stats() + "\"}");
        spinner.setVisibility(View.VISIBLE);
        requestUrl(
            "failover",
            alt[0],
            0,
            0,
            (url, mime, error) -> {
                if (url == null) {
                    // This one couldn't be opened: try the next, else stop with the original error text
                    if (!failover(why)) close("error", null);
                    return;
                }
                channelId = alt[0];
                titleView.setText(alt[1]);
                switchTo(url, mime, false);
                android.widget.Toast.makeText(this, "Switched to " + alt[1], android.widget.Toast.LENGTH_SHORT).show();
            }
        );
        return true;
    }

    /** From kick-off could not play: back to live with the honest note (once per failure). */
    private void kickOffFailed(String why) {
        if (kickOffFailing || closing) return;
        kickOffFailing = true;
        emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"catch-up failed: " + why + "\"}");
        // it played a while first: it stopped, rather than never working
        backToLiveAfterKickOff(player != null && player.getCurrentPosition() >= KICKOFF_PLAYED_MS ? CATCHUP_STOPPED : CATCHUP_FAILED);
    }

    private void backToLiveAfterKickOff(String note) {
        final String forChannel = channelId;
        requestUrl(
            "live",
            channelId,
            0,
            0,
            (url, mime, error) -> {
                kickOffFailing = false;
                if (closing || !java.util.Objects.equals(forChannel, channelId)) return; // another channel took over while this was asked for
                if (url == null) {
                    android.widget.Toast.makeText(this, "Back to live".equals(note) ? "Can't go back to live" : "Reconnected".equals(note) ? ("full".equals(error) ? kickOffRefusal(error) : "Can't reconnect") : note, android.widget.Toast.LENGTH_LONG).show();
                    close("ended", null);
                    return;
                }
                fromKickOff = false;
                if (kickOffButton != null) kickOffButton.setText("From kick-off");
                switchTo(url, mime, false);
                updatePip();
                android.widget.Toast.makeText(this, note, android.widget.Toast.LENGTH_LONG).show();
            }
        );
    }

    /** The note when /play refused From kick-off: the server's own text when it sent one (the web app passes it), else the honest line. */
    static String kickOffRefusal(String error) {
        if ("full".equals(error)) return "Every connection to this provider is in use.";
        if (error == null || error.isEmpty() || "unreachable".equals(error) || "timeout".equals(error) || "no web app".equals(error) || error.startsWith("Server said")) return CATCHUP_FAILED;
        return error;
    }

    /** "From kick-off" (catch-up from the programme's start) or "Back to live". */
    private void toggleKickOff() {
        boolean toStart = !fromKickOff;
        kickOffButton.setEnabled(false);
        requestUrl(
            toStart ? "kickoff" : "live",
            channelId,
            toStart ? programmeStart : 0,
            toStart ? programmeStop : 0,
            (url, mime, error) -> {
                kickOffButton.setEnabled(true);
                if (url == null) {
                    android.widget.Toast.makeText(this, toStart ? kickOffRefusal(error) : "Can't go back to live", android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                fromKickOff = toStart;
                kickOffButton.setText(toStart ? "\u25CF Back to live" : "From kick-off");
                switchTo(url, mime, toStart);
                updatePip();
            }
        );
    }

    private void emitEvent(String name, String json) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        try {
            p.emit(name, new JSObject(json));
        } catch (org.json.JSONException ignored) {
            // diagnostic only
        }
    }

    private void addPreGameCard(FrameLayout root) {
        preCard = new android.widget.LinearLayout(this);
        preCard.setOrientation(android.widget.LinearLayout.VERTICAL);
        preCard.setBackgroundColor(0xD9000000);
        preCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        preText = new TextView(this);
        preText.setTextColor(Color.WHITE);
        preText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        preCard.addView(preText);
        android.widget.LinearLayout buttons = new android.widget.LinearLayout(this);
        buttons.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(10), 0, 0);
        TextView remind = pill("Remind me", 0xCC444444);
        remind.setOnClickListener(v -> preGameAction("remind", null));
        buttons.addView(remind);
        if (!preChannels.isEmpty()) {
            TextView others = pill("Other channels", 0xCC444444);
            android.widget.LinearLayout.LayoutParams olp = new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.leftMargin = dp(10);
            others.setOnClickListener(v -> pickOtherChannel());
            buttons.addView(others, olp);
        }
        preCard.addView(buttons);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = dp(24);
        lp.bottomMargin = dp(88);
        root.addView(preCard, lp);
        // Portrait stacks the note under the card: re-place it once the card has its height
        preCard.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) root.post(this::applyLayout);
        });
        showPreCard();
        // "Started" at the real start
        handler.postDelayed(
            () -> {
                if (closing) return;
                hidePreCard();
                preCard = null;
                android.widget.Toast.makeText(this, "Started", android.widget.Toast.LENGTH_SHORT).show();
            },
            Math.max(0, startsAtMs - System.currentTimeMillis())
        );
    }

    private final Runnable hidePre = this::hidePreCard;

    private void showPreCard() {
        if (preCard == null || isAutoMatchActive()) return;
        long now = System.currentTimeMillis();
        if (startsAtMs <= now) return;
        long mins = (startsAtMs - now + 59_999) / 60_000;
        String in = mins < 60 ? "in " + mins + " min" : "in " + (mins / 60) + "h" + (mins % 60 > 0 ? " " + (mins % 60) + "m" : "");
        String at = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(startsAtMs));
        preText.setText("Pre-game \u2014 the event starts at " + at + " (" + in + ")");
        preCard.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hidePre);
        handler.postDelayed(hidePre, PRE_CARD_MS);
    }

    private void hidePreCard() {
        if (preCard != null) preCard.setVisibility(View.GONE);
    }

    private void pickOtherChannel() {
        String[] names = new String[preChannels.size()];
        for (int k = 0; k < names.length; k++) names[k] = preChannels.get(k)[1];
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Other channels")
            .setItems(names, (d, which) -> preGameAction("channel", preChannels.get(which)[0]))
            .show();
    }

    /** "Other channels" during a game: play the one picked here. */
    private void pickChannel(java.util.List<String[]> all) {
        final java.util.List<String[]> rest = new java.util.ArrayList<>();
        for (String[] c : all) if (!c[0].equals(channelId)) rest.add(c);
        if (closing || rest.isEmpty()) return;
        String[] names = new String[rest.size()];
        for (int k = 0; k < names.length; k++) names[k] = rest.get(k)[1];
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Other channels")
            .setItems(names, (d, which) -> switchChannelInPlace(rest.get(which)[0], rest.get(which)[1]))
            .show();
    }

    /** Back to the web app: `matchInfo` / `liveStats` with `{matchId, channelId?}`. */
    private void matchAction(String event) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("matchId", matchId);
        if (channelId != null) o.put("channelId", channelId);
        p.emit(event, o);
    }

    private android.widget.LinearLayout.LayoutParams gap() {
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(10);
        return lp;
    }

    /** Back to the web app: `pregameAction {action: remind | channel, channelId?}`. */
    private void preGameAction(String action, String forChannel) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("action", action);
        if (forChannel != null) o.put("channelId", forChannel);
        else if (channelId != null) o.put("channelId", channelId);
        p.emit("pregameAction", o);
        // Another channel: the web app reopens the player on it when open() resolves, so this one closes now
        if ("channel".equals(action)) close("back", null);
    }

    private TextView pill(String text, int background) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setBackgroundColor(background);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setMinWidth(dp(44));
        t.setMinHeight(dp(44));
        return t;
    }

    private static HttpDataSource.InvalidResponseCodeException httpError(Throwable t) {
        while (t != null) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException) return (HttpDataSource.InvalidResponseCodeException) t;
            t = t.getCause();
        }
        return null;
    }

    private JSObject errorDetails(PlaybackException error, HttpDataSource.InvalidResponseCodeException http) {
        JSObject o = new JSObject();
        o.put("errorCode", error.getErrorCodeName());
        o.put("message", String.valueOf(error.getMessage()));
        Throwable cause = error.getCause();
        if (cause != null) o.put("cause", cause.getClass().getSimpleName() + ": " + cause.getMessage());
        if (http != null) {
            o.put("httpStatus", http.responseCode);
            String iptv = header(http.headerFields, "X-Iptv-Error");
            if (iptv != null) o.put("iptvError", iptv);
        }
        if (player != null) {
            o.put("positionMs", player.getCurrentPosition());
            if (player.getAudioFormat() != null) o.put("audio", String.valueOf(player.getAudioFormat().sampleMimeType));
            if (player.getVideoFormat() != null) o.put("video", String.valueOf(player.getVideoFormat().sampleMimeType));
        }
        o.put("live", live);
        return o;
    }

    private static String header(Map<String, List<String>> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && e.getValue() != null && !e.getValue().isEmpty()) return e.getValue().get(0);
        }
        return null;
    }

    private void emitProgress() {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null || player == null) return;
        long d = player.getDuration();
        if (d == C.TIME_UNSET || d <= 0) return;
        JSObject o = new JSObject();
        o.put("positionMs", player.getCurrentPosition());
        o.put("durationMs", d);
        p.emit("progress", o);
    }

    /** A new open() replaced this player (its call was answered already). */
    void closeReplaced() {
        close("replaced", null);
    }

    private void close(String reason, PlaybackException error) {
        close(reason, error, null, null);
    }

    private void close(String reason, PlaybackException error, String errorMessage, String errorCode) {
        if (closing) return;
        closing = true;
        long savedMatchPos = iptvSubs != null ? iptvSubs.getSavedPositionMs() : 0L;
        long savedMatchDur = iptvSubs != null ? iptvSubs.getSavedDurationMs() : 0L;
        if (iptvSubs != null) iptvSubs.onClose();
        handler.removeCallbacksAndMessages(null);
        if (playLog != null && player != null) {
            long now = android.os.SystemClock.elapsedRealtime();
            playLog.end(now, System.currentTimeMillis());
            perfWindow(now);
            sendPerf();
        }
        // One line per live session, so dropped frames (glitches) show even when nothing stalled
        if (live) emitEvent("failover", "{\"from\":\"" + channelId + "\",\"to\":\"" + channelId + "\",\"why\":\"session end " + reason + stats() + "\"}");
        Intent data = new Intent();
        data.putExtra(RESULT_REASON, reason);
        if (channelId != null) data.putExtra(RESULT_CHANNEL_ID, channelId);
        if (player != null) {
            data.putExtra(RESULT_POSITION_MS, player.getCurrentPosition());
            long d = player.getDuration();
            data.putExtra(RESULT_DURATION_MS, d == C.TIME_UNSET ? 0 : d);
        } else if (savedMatchPos > 0L || savedMatchDur > 0L) {
            data.putExtra(RESULT_POSITION_MS, savedMatchPos);
            data.putExtra(RESULT_DURATION_MS, savedMatchDur);
        }
        if (error != null) {
            HttpDataSource.InvalidResponseCodeException http = httpError(error);
            data.putExtra(RESULT_ERROR, String.valueOf(error.getMessage()));
            data.putExtra(RESULT_ERROR_CODE, error.getErrorCodeName());
            if (http != null) {
                data.putExtra(RESULT_HTTP_STATUS, http.responseCode);
                String iptv = header(http.headerFields, "X-Iptv-Error");
                if (iptv != null) data.putExtra(RESULT_IPTV_ERROR, iptv);
            }
        } else if (errorMessage != null && !errorMessage.isEmpty()) {
            data.putExtra(RESULT_ERROR, errorMessage);
            data.putExtra(RESULT_ERROR_CODE, errorCode != null ? errorCode : "");
        }
        setResult(RESULT_OK, data);
        // The player runs in its own task (the mini player floats over the app), so open() is answered directly
        PlayerPlugin.closed(session, data);
        release();
        finish();
    }

    private void release() {
        avcPolicy.reset();
        if (iptvSubs != null) iptvSubs.detachPlayer();
        if (player != null) {
            player.removeListener(listener);
            player.removeAnalyticsListener(analyticsListener);
            player.release();
            player = null;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (iptvSubs != null) iptvSubs.setVisible(true);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (iptvSubs != null) iptvSubs.setVisible(false);
        // Leaving the app frees the provider's one connection at once (as the web player does on pagehide)
        if (!isChangingConfigurations()) close("back", null);
    }

    private boolean manualRotation;

    private void updateCenteredPlay() {
        if (centeredPlay == null || player == null || pauseFlash == null) return;
        boolean readyPause = player.getPlaybackState() == Player.STATE_READY && !player.getPlayWhenReady();
        centeredPlay.setVisibility(readyPause && !inPip() && pauseFlash.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
    }

    private void rotatePlayer() {
        manualRotation = true;
        boolean landscape = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void applyRotationRule() {
        if (manualRotation || isInPictureInPictureMode()) return;
        boolean autoRotate = android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        setRequestedOrientation(autoRotate ? ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    private final android.database.ContentObserver rotationLockObserver =
        new android.database.ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                manualRotation = false;
                applyRotationRule();
            }
        };

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (iptvSubs != null) iptvSubs.onConfigurationChanged();
        root.post(this::applyLayout);
    }

    // ---- Layout: portrait = 16:9 video on top + panel below; landscape and the mini player = full-screen video ----

    private boolean inPip() {
        return isInPictureInPictureMode();
    }

    private void applyLayout() {
        if (root == null || view == null || closing) return;
        int w = root.getWidth();
        int h = root.getHeight();
        if (w == 0 || h == 0) return;
        boolean pip = inPip();
        boolean portrait = h > w && !pip;
        int top = portrait ? dp(PORTRAIT_TOP_DP) : 0;
        int height = portrait ? w * 9 / 16 : FrameLayout.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (lp.height != height || lp.topMargin != top) {
            lp.height = height;
            lp.topMargin = top;
            lp.gravity = Gravity.TOP;
            view.setLayoutParams(lp);
        }
        if (matchPanel != null) matchPanel.show(portrait, top + (portrait ? height : 0));
        if (skipShown != null) placeSkip();
        // Pre-game card and note: over the picture's foot in landscape; in portrait a banner at the top of the panel
        int panelTop = top + (portrait ? height : 0);
        placeBanner(preCard, portrait, panelTop, Gravity.BOTTOM | Gravity.START, dp(24), dp(88));
        placeBanner(noteView, portrait, panelTop + (preCard != null && preCard.getVisibility() == View.VISIBLE ? preCard.getHeight() : 0), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(72));
        // The spinner sits on the picture
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) spinner.getLayoutParams();
        int spinTop = portrait ? top + height / 2 - dp(24) : 0;
        int spinGravity = portrait ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER;
        if (sp.topMargin != spinTop || sp.gravity != spinGravity) {
            sp.topMargin = spinTop;
            sp.gravity = spinGravity;
            spinner.setLayoutParams(sp);
        }
        int centerTop = portrait ? top + height / 2 - dp(28) : 0;
        int centerGravity = portrait ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER;
        for (View action : new View[] {centeredPlay, pauseFlash}) {
            if (action == null) continue;
            FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams) action.getLayoutParams();
            if (cp.topMargin != centerTop || cp.gravity != centerGravity) {
                cp.topMargin = centerTop;
                cp.gravity = centerGravity;
                action.setLayoutParams(cp);
            }
        }
        // Portrait has the panel's Info and live tabs; landscape keeps ⓘ and the Live drawer
        if (infoButton != null) infoButton.setVisibility(portrait || matchHidden ? View.GONE : View.VISIBLE);
        boolean liveHidden = liveFeed != null && liveFeed.hidden;
        if (liveButton != null) liveButton.setVisibility(portrait || liveHidden ? View.GONE : View.VISIBLE);
        if ((portrait || pip) && liveDrawer != null) liveDrawer.hideNow();
        updateFeedSpeed();
    }

    private void placeBanner(View v, boolean portrait, int panelTop, int landGravity, int landLeft, int landBottom) {
        if (v == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        int width = portrait ? FrameLayout.LayoutParams.MATCH_PARENT : FrameLayout.LayoutParams.WRAP_CONTENT;
        int gravity = portrait ? Gravity.TOP | Gravity.START : landGravity;
        int topMargin = portrait ? panelTop : 0;
        int left = portrait ? 0 : landLeft;
        int bottom = portrait ? 0 : landBottom;
        if (lp.width != width || lp.gravity != gravity || lp.topMargin != topMargin || lp.leftMargin != left || lp.bottomMargin != bottom) {
            lp.width = width;
            lp.gravity = gravity;
            lp.topMargin = topMargin;
            lp.leftMargin = left;
            lp.bottomMargin = bottom;
            v.setLayoutParams(lp);
        }
        // Above the panel (added later)
        if (portrait) v.bringToFront();
    }

    private void updateFeedSpeed() {
        if (liveFeed == null) return;
        liveFeed.setFast((liveDrawer != null && liveDrawer.isOpen()) || (matchPanel != null && matchPanel.showsLive()));
    }

    private final MatchPanel.Host panelHost =
        new MatchPanel.Host() {
            @Override
            public String currentChannelId() {
                return channelId;
            }

            @Override
            public void switchChannel(String id, String name) {
                switchChannelInPlace(id, name);
            }

            @Override
            public void matchAction(String action) {
                emitMatchAction(action);
            }

            @Override
            public void onPanelTabChanged() {
                updateFeedSpeed();
            }

            @Override
            public void onMatchHidden() {
                matchHidden = true;
                root.post(PlayerActivity.this::applyLayout);
            }
        };

    /** "Where to watch" in the portrait Info tab: play [id] here (link via needUrl "switch"), then tell the web app. */
    private void switchChannelInPlace(String id, String name) {
        if (closing || id == null || id.equals(channelId)) return;
        spinner.setVisibility(View.VISIBLE);
        requestUrl(
            "switch",
            id,
            0,
            0,
            (url, mime, error) -> {
                if (url == null) {
                    if (player != null) spinner.setVisibility(player.getPlaybackState() == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                    android.widget.Toast.makeText(this, "Can't play " + name, android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                String from = channelId;
                channelId = id;
                channelTitle = name;
                tried.add(id);
                titleView.setText(name);
                fromKickOff = false;
                if (kickOffButton != null) kickOffButton.setText("From kick-off");
                switchTo(url, mime, false);
                updatePip();
                if (matchPanel != null) matchPanel.onChannelChanged();
                PlayerPlugin p = PlayerPlugin.current;
                if (p != null) {
                    JSObject o = new JSObject();
                    if (from != null) o.put("from", from);
                    o.put("to", id);
                    o.put("name", name);
                    p.emit("channelSwitch", o);
                }
            }
        );
    }

    /** Back to the web app: `matchAction {action: remind | record, matchId, channelId?}`. */
    private void emitMatchAction(String action) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("action", action);
        o.put("matchId", matchId);
        if (channelId != null) o.put("channelId", channelId);
        p.emit("matchAction", o);
        android.widget.Toast.makeText(this, "remind".equals(action) ? "Setting a reminder…" : "Recording…", android.widget.Toast.LENGTH_SHORT).show();
    }

    /** A note from the web app (kick-off, full time): a toast on screen, a notification in the mini player. */
    void notice(String text, boolean spoiler) {
        if (closing) return;
        // a result (full time) never lands while he watches the game from kick-off or a recording
        if (spoiler && (fromKickOff || !live)) return;
        boolean onScreen = !inPip() && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
        if (onScreen) android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show();
        else postAlert(text, null);
    }

    // ---- Chapters + Skip intro / recap / credits (TV parity §5; web lib/skipParts.ts) -------------------------------

    /** A part the chapters name (web skipParts SkipSeg), in ms. */
    static final class SkipSeg {
        final String kind;
        final long startMs;
        final long endMs;

        SkipSeg(String kind, long startMs, long endMs) {
            this.kind = kind;
            this.startMs = startMs;
            this.endMs = endMs;
        }

        /** One part (kind + start): a second recap gets its own 10 s and its own dismiss. */
        String key() {
            return kind + "@" + startMs;
        }
    }

    /** web skipParts SHOW_SEC / TAIL_SEC / END_MARGIN_SEC. */
    private static final long SKIP_SHOW_MS = 10_000;
    private static final long SKIP_TAIL_MS = 3_000;
    private static final long SKIP_END_MARGIN_MS = 1_500;
    private static final long SKIP_TICK_MS = 500;
    private final java.util.List<SkipSeg> skipSegs = new java.util.ArrayList<>();
    private final java.util.Map<String, Long> skipFirstSeen = new java.util.HashMap<>();
    private final java.util.Set<String> skipDismissed = new java.util.HashSet<>();
    private boolean skipHasNext;
    private TextView skipButton;
    /** The part the button is for while it shows; null = hidden. */
    private SkipSeg skipShown;
    private final Runnable skipTick =
        new Runnable() {
            @Override
            public void run() {
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
                updateSkip();
                if (!closing && !skipSegs.isEmpty()) handler.postDelayed(this, SKIP_TICK_MS);
            }
        };

    /**
     * From the web app once the server has read the file's chapters (it asks again while "not probed yet", so this comes
     * after open): chapter starts as marks on the seek bar, and the parts to offer a skip for. Films and episodes only.
     */
    void setChapters(long[] marksMs, java.util.List<SkipSeg> segs, boolean hasNext) {
        if (closing || live || view == null) return;
        long[] marks = marksMs == null ? new long[0] : marksMs;
        view.setExtraAdGroupMarkers(marks, new boolean[marks.length]);
        skipSegs.clear();
        if (segs != null) skipSegs.addAll(segs);
        skipHasNext = hasNext;
        skipFirstSeen.clear();
        skipDismissed.clear();
        handler.removeCallbacks(skipTick);
        if (skipSegs.isEmpty()) {
            hideSkip();
            return;
        }
        if (skipButton == null) {
            skipButton = pill("", 0xF2F2F2F0);
            skipButton.setTextColor(0xFF0A0A0A);
            skipButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            skipButton.setPadding(dp(22), dp(10), dp(22), dp(10));
            skipButton.setGravity(Gravity.CENTER);
            skipButton.setVisibility(View.GONE);
            skipButton.setOnClickListener(v -> onSkipClick());
            root.addView(skipButton, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END));
        }
        if (!isAutoMatchActive()) handler.post(skipTick);
    }

    private SkipSeg activeSkip(long posMs) {
        for (SkipSeg x : skipSegs) {
            if (posMs >= x.startMs && posMs < x.endMs - SKIP_TAIL_MS) return x;
        }
        return null;
    }

    private void updateSkip() {
        if (player == null || closing || skipButton == null) return;
        long pos = player.getCurrentPosition();
        SkipSeg seg = activeSkip(pos);
        boolean show = false;
        if (seg != null && !skipDismissed.contains(seg.key()) && !inPip()) {
            Long first = skipFirstSeen.get(seg.key());
            if (first == null) {
                skipFirstSeen.put(seg.key(), pos);
                first = pos;
            }
            long d = pos - first;
            show = d >= 0 && d < SKIP_SHOW_MS;
        }
        if (!show) {
            hideSkip();
            return;
        }
        if (skipShown != seg) {
            skipShown = seg;
            skipButton.setText(skipLabel(seg.kind));
            skipButton.setContentDescription(skipLabel(seg.kind));
        }
        placeSkip();
        if (skipButton.getVisibility() != View.VISIBLE) {
            skipButton.setVisibility(View.VISIBLE);
            skipButton.bringToFront();
        }
    }

    private void hideSkip() {
        skipShown = null;
        if (skipButton != null) skipButton.setVisibility(View.GONE);
    }

    private static String skipLabel(String kind) {
        if ("intro".equals(kind)) return "Skip intro";
        if ("recap".equals(kind)) return "Skip recap";
        return "Skip credits";
    }

    /** Bottom right of the picture, above the controller's seek bar (portrait: the 16:9 box at the top). */
    private void placeSkip() {
        if (skipButton == null || root == null) return;
        int w = root.getWidth();
        int h = root.getHeight();
        boolean portrait = h > w && !inPip();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) skipButton.getLayoutParams();
        int gravity = portrait ? Gravity.TOP | Gravity.END : Gravity.BOTTOM | Gravity.END;
        int topMargin = portrait ? Math.max(0, dp(PORTRAIT_TOP_DP) + w * 9 / 16 - dp(44) - dp(64)) : 0;
        int bottomMargin = portrait ? 0 : dp(96);
        int right = dp(24);
        if (lp.gravity != gravity || lp.topMargin != topMargin || lp.bottomMargin != bottomMargin || lp.rightMargin != right) {
            lp.gravity = gravity;
            lp.topMargin = topMargin;
            lp.bottomMargin = bottomMargin;
            lp.rightMargin = right;
            skipButton.setLayoutParams(lp);
        }
    }

    /** Tap: to the part's end, short of the file's end (credits included: the player's own end handling follows). */
    private void onSkipClick() {
        SkipSeg seg = skipShown;
        if (seg == null || player == null || closing) return;
        skipDismissed.add(seg.key());
        hideSkip();
        long to = seg.endMs;
        long d = player.getDuration();
        if (d != C.TIME_UNSET && d > SKIP_END_MARGIN_MS) to = Math.min(to, d - SKIP_END_MARGIN_MS);
        player.seekTo(Math.max(0, to));
    }

    // ---- Language rules (web lib/iptvTracks.ts pickIptvTracks) ------------------------------------------------

    /** Preferred audio languages first; subtitles in the subtitle languages when "always subtitles" is on. */
    private void applyLanguagePrefs(Intent in) {
        String[] a = in.getStringArrayExtra(EXTRA_AUDIO_LANGS);
        String[] s = in.getStringArrayExtra(EXTRA_SUB_LANGS);
        audioLangs = a == null ? new String[0] : a;
        subLangs = s == null || s.length == 0 ? audioLangs : s;
        defaultTextLangs = player.getTrackSelectionParameters().preferredTextLanguages.toArray(new String[0]);
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        if (audioLangs.length > 0) b.setPreferredAudioLanguages(audioLangs);
        alwaysSubsOn = in.getBooleanExtra(EXTRA_ALWAYS_SUBS, false);
        if (iptvSubs != null && iptvSubs.shouldBlockAutoSubtitles()) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else if (alwaysSubsOn && subLangs.length > 0) {
            b.setPreferredTextLanguages(subLangs);
            langDone = true;
        }
        player.setTrackSelectionParameters(b.build());
        if (audioLangs.length == 0) langDone = true;
    }

    /** Once: the audio playing is in a known language he doesn't list, so subtitles in his languages come on. */
    private void foreignAudioSubtitles(Tracks tracks) {
        if (langDone || player == null || (iptvSubs != null && iptvSubs.shouldBlockAutoSubtitles())) return;
        String playing = null;
        boolean anyAudio = false;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            anyAudio = true;
            for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i)) playing = g.getTrackFormat(i).language;
        }
        if (!anyAudio) return; // tracks not known yet
        langDone = true;
        if (playing == null || playing.isEmpty() || "und".equals(playing)) return;
        String p = androidx.media3.common.util.Util.normalizeLanguageCode(playing);
        for (String l : audioLangs) if (p != null && p.equals(androidx.media3.common.util.Util.normalizeLanguageCode(l))) return;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setPreferredTextLanguages(subLangs).build());
    }

    // ---- Alerts: a toast on screen, a heads-up notification in the mini player -------------------------------

    private final LiveAlerts.Sink alertSink =
        new LiveAlerts.Sink() {
            @Override
            public void alert(String text, String side) {
                if (closing) return;
                boolean onScreen = !inPip() && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
                if (onScreen) android.widget.Toast.makeText(PlayerActivity.this, text, android.widget.Toast.LENGTH_LONG).show();
                else postAlert(text, side);
            }

            @Override
            public String teamName(String side) {
                return matchPanel == null ? null : matchPanel.teamShortFor(side);
            }

            @Override
            public void moment(String label, String side, String detail) {
                if (closing) return;
                LiveTeams t = matchPanel == null ? LiveTeams.NONE : matchPanel.teams();
                int color = side == null || !t.known ? Broadcast.LIVE : t.side(side);
                // The strip's 2 s wipe where a live view shows; else (closed panel, mini player) an alert
                boolean shown = !inPip() && ((liveDrawer != null && liveDrawer.flash(label, detail, color)) || (matchPanel != null && matchPanel.flash(label, detail, color)));
                if (!shown && flipAlertsOn) alert("\u26A1  " + label + (detail == null ? "" : " · " + detail), side);
            }
        };

    private boolean canNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        return androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private void postAlert(String text, String side) {
        if (!canNotify()) return;
        androidx.core.app.NotificationManagerCompat nm = androidx.core.app.NotificationManagerCompat.from(this);
        nm.createNotificationChannel(
            new androidx.core.app.NotificationChannelCompat.Builder(ALERT_CHANNEL, androidx.core.app.NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName("Live alerts")
                .setDescription("Fantasy scoring and odds flips while the mini player is open")
                .build()
        );
        androidx.core.app.NotificationCompat.Builder b =
            new androidx.core.app.NotificationCompat.Builder(this, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_live)
                .setContentTitle(channelTitle == null || channelTitle.isEmpty() ? "Live" : channelTitle)
                .setContentText(text)
                .setStyle(new androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setTimeoutAfter(ALERT_TIMEOUT_MS);
        if ("me".equals(side)) b.setColor(0xFF4CAF50);
        else if ("opp".equals(side)) b.setColor(0xFFE5534B);
        try {
            nm.notify(ALERT_ID_BASE + (alertSeq++ % 20), b.build());
        } catch (SecurityException ignored) {
            // permission withdrawn meanwhile
        }
    }

    /** Android 13+: ask for notifications the first time a live match with alerts plays (alerts in the mini player). */
    private void askForNotificationsOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        android.content.SharedPreferences prefs = getSharedPreferences("jellytip-player", MODE_PRIVATE);
        if (prefs.getBoolean("askedNotifications", false)) return;
        prefs.edit().putBoolean("askedNotifications", true).apply();
        androidx.core.app.ActivityCompat.requestPermissions(this, new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 41);
    }

    // ---- Mini player (picture-in-picture, Android 8+) --------------------------------------------------------

    private boolean supportsPip() {
        return android.os.Build.VERSION.SDK_INT >= 26 && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private String pipAction() {
        return getPackageName() + ".PIP_CONTROL";
    }

    private void enterPip() {
        if (android.os.Build.VERSION.SDK_INT < 26 || !supportsPip() || closing || isAutoMatchActive()) return;
        try {
            enterPictureInPictureMode(pipParams());
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            // not allowed right now
        }
    }

    /** Home / gesture away while playing: Android 12+ enters by itself (setAutoEnterEnabled); 8-11 do it here. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (android.os.Build.VERSION.SDK_INT < 31 && player != null && player.getPlayWhenReady() && !closing && !isAutoMatchActive()) enterPip();
    }

    private void updatePip() {
        if (android.os.Build.VERSION.SDK_INT < 26 || !supportsPip() || closing) return;
        try {
            setPictureInPictureParams(pipParams());
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            // not now
        }
    }

    @androidx.annotation.RequiresApi(26)
    private android.app.PictureInPictureParams pipParams() {
        android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder().setAspectRatio(new android.util.Rational(16, 9));
        android.graphics.Rect hint = new android.graphics.Rect();
        if (view != null && view.getGlobalVisibleRect(hint) && hint.width() > 0) b.setSourceRectHint(hint);
        boolean playing = AutoMatchPolicy.shouldEnableAutoPip(player != null && player.getPlayWhenReady(), stuckCard != null, closing, isAutoMatchActive());
        java.util.List<android.app.RemoteAction> actions = new java.util.ArrayList<>();
        actions.add(pipAction(PIP_PLAY_PAUSE, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play"));
        if (fromKickOff || growing) actions.add(pipAction(PIP_LIVE, android.R.drawable.ic_media_next, "Back to live"));
        actions.add(pipAction(PIP_CLOSE, android.R.drawable.ic_menu_close_clear_cancel, "Close"));
        int max = getMaxNumPictureInPictureActions();
        while (actions.size() > max && actions.size() > 1) actions.remove(actions.size() - 2); // keep Close
        b.setActions(actions);
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(playing);
        return b.build();
    }

    @androidx.annotation.RequiresApi(26)
    private android.app.RemoteAction pipAction(int control, int icon, String title) {
        Intent i = new Intent(pipAction()).setPackage(getPackageName()).putExtra("control", control);
        android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, control, i, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        return new android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), title, title, pi);
    }

    private final android.content.BroadcastReceiver pipReceiver =
        new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, Intent intent) {
                if (closing) return;
                int ctrl = intent.getIntExtra("control", 0);
                if (ctrl == PIP_CLOSE) {
                    close("back", null);
                    return;
                }
                if (!AutoMatchPolicy.shouldAllowPlayerJob(closing, player != null, isAutoMatchActive())) return;
                switch (ctrl) {
                    case PIP_PLAY_PAUSE:
                        if (stuckCard != null) retryStuck();
                        else player.setPlayWhenReady(!player.getPlayWhenReady());
                        break;
                    case PIP_LIVE:
                        if (fromKickOff && kickOffButton != null) toggleKickOff();
                        else if (growing) jumpToLive();
                        break;
                    default:
                        break;
                }
            }
        };

    /** The mini player shows only the picture: no controls, buttons, drawer or panel. */
    private void onPipChanged(boolean pip) {
        if (closing || view == null) return;
        // The web app leaves the player route while the mini player floats (the app underneath stays usable)
        PlayerPlugin p = PlayerPlugin.current;
        if (p != null) {
            JSObject o = new JSObject();
            o.put("active", pip);
            p.emit("pipChanged", o);
        }
        if (pip) {
            view.hideController();
            view.setUseController(false);
            if (centeredPlay != null) centeredPlay.setVisibility(View.GONE);
            if (pauseFlash != null) pauseFlash.setVisibility(View.GONE);
            for (View o : overlays) o.setVisibility(View.GONE);
            closeTracksMenu();
            hidePreCard();
            if (noteView != null) noteView.setVisibility(View.GONE);
            if (stuckCard != null) stuckCard.setVisibility(View.GONE);
            if (liveDrawer != null) liveDrawer.hideNow();
            if (iptvSubs != null) iptvSubs.onPipChanged(true);
        } else {
            if (AutoMatchPolicy.shouldRestoreControllerOnPipExit(isAutoMatchActive())) {
                view.setUseController(true);
                view.showController();
                updateCenteredPlay();
            }
            if (stuckCard != null && !isAutoMatchActive()) stuckCard.setVisibility(View.VISIBLE);
            applyRotationRule();
            if (iptvSubs != null) iptvSubs.onPipChanged(false);
        }
        root.post(this::applyLayout);
    }


    @Override
    protected void onDestroy() {
        // Gone without closing (the system finished it): still answer open()
        if (!closing && !isChangingConfigurations()) close("back", null);
        if (iptvSubs != null) iptvSubs.onClose();
        if (liveFeed != null) liveFeed.release();
        if (matchPanel != null) matchPanel.release();
        if (liveAlerts != null) liveAlerts.release();
        if (pipReceiverOn) unregisterReceiver(pipReceiver);
        getContentResolver().unregisterContentObserver(rotationLockObserver);
        handler.removeCallbacksAndMessages(null);
        release();
        super.onDestroy();
    }

    private static String mimeFor(String url, String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        String path = Uri.parse(url).getPath();
        path = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (path.endsWith(".m3u8") || m.contains("mpegurl")) return MimeTypes.APPLICATION_M3U8;
        if (path.endsWith(".ts") || m.contains("mp2t")) return MimeTypes.VIDEO_MP2T;
        return null;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

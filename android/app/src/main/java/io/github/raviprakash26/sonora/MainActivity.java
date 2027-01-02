package io.github.raviprakash26.sonora;

import android.Manifest;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import org.json.JSONObject;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.widget.VideoView;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.MediaSession;
import org.mozilla.geckoview.WebExtension;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.UUID;

/**
 * Native SONORA shell. It hosts the existing web player in GeckoView and
 * installs the pinned AdGuard Firefox Mobile WebExtension from APK assets.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "SONORA";
    private static final String ADGUARD_ASSET_URI = "resource://android/assets/adguard/";
    private static final String BACKGROUND_PLAYBACK_ASSET_URI = "resource://android/assets/background-playback/";
    private static final String MEDIA_CONTROLS_ASSET_URI = "resource://android/assets/media-controls/";
    private static final int FILE_PICKER_REQUEST = 4107;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 4108;

    private static GeckoRuntime runtime;
    private static GeckoSession sharedSession;
    private static volatile WebExtension.Port mediaControlsPort;
    private static volatile MediaSession activeMediaSession;
    private static volatile MediaSession.Metadata currentMetadata;
    private static volatile MediaSession.PositionState currentPosition;
    private static volatile Bitmap currentArtwork;
    private static volatile boolean currentPlaying;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final int APP_BACKGROUND = 0xFF0E1B2C;
    private static final int SPLASH_DARK_BACKGROUND = 0xFF0E1B2C;
    private static final int SPLASH_LIGHT_BACKGROUND = 0xFFEDF3F8;
    private static final int SPLASH_LIGHT_TRANSITION_MS = 2350;

    private FrameLayout rootLayout;
    private VideoView splashVideoView;
    private ValueAnimator splashBackgroundAnimator;
    private int currentSplashBackgroundColor = SPLASH_DARK_BACKGROUND;
    private boolean splashPrepared;
    private boolean splashFinished;
    private boolean splashActivityResumed;
    private boolean splashBackgroundTransitionStarted;
    private final Runnable splashVideoTimeoutRunnable = () -> {
        if (!splashFinished && !splashPrepared) finishSplashVideo(splashVideoView);
    };

    private final Runnable splashBackgroundRunnable = new Runnable() {
        @Override
        public void run() {
            if (splashFinished || splashVideoView == null || rootLayout == null
                    || !splashActivityResumed) return;

            int positionMs = splashVideoView.getCurrentPosition();
            if (positionMs < SPLASH_LIGHT_TRANSITION_MS) {
                mainHandler.postDelayed(this, SPLASH_LIGHT_TRANSITION_MS - positionMs);
                return;
            }

            splashBackgroundTransitionStarted = true;
            if (splashBackgroundAnimator != null) splashBackgroundAnimator.cancel();
            splashBackgroundAnimator = ValueAnimator.ofObject(
                    new ArgbEvaluator(), currentSplashBackgroundColor, SPLASH_LIGHT_BACKGROUND);
            splashBackgroundAnimator.setDuration(450);
            splashBackgroundAnimator.addUpdateListener(animation -> {
                currentSplashBackgroundColor = (Integer) animation.getAnimatedValue();
                if (rootLayout != null) rootLayout.setBackgroundColor(currentSplashBackgroundColor);
            });
            splashBackgroundAnimator.start();
        }
    };
    private boolean sonoraPageLoaded;
    private boolean adGuardStartupComplete;
    private boolean backgroundPlaybackStartupComplete;
    private boolean mediaControlsStartupComplete;
    private GeckoView geckoView;
    private GeckoSession.PromptDelegate.FilePrompt pendingFilePrompt;
    private GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;
    private boolean canGoBack;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        window.setStatusBarColor(0xFF0E1B2C);
        window.setNavigationBarColor(0xFF0E1B2C);

        // Android 15+ enforces edge-to-edge for apps targeting API 35+.
        // Keep the native player viewport inside the system-bar safe area so
        // the status icons never overlap SONORA's search/header controls.
        FrameLayout root = new FrameLayout(this);
        rootLayout = root;
        // Keep the zoomed splash surface clipped to the physical screen bounds.
        root.setClipChildren(true);
        root.setClipToPadding(true);
        root.setBackgroundColor(APP_BACKGROUND);

        geckoView = new GeckoView(this);
        FrameLayout.LayoutParams webParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(geckoView, webParams);

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            final int topInset;
            final int bottomInset;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                topInset = insets.getInsets(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                bottomInset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            } else {
                topInset = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
            }

            FrameLayout.LayoutParams params =
                    (FrameLayout.LayoutParams) geckoView.getLayoutParams();
            if (params.topMargin != topInset || params.bottomMargin != bottomInset) {
                params.topMargin = topInset;
                params.bottomMargin = bottomInset;
                geckoView.setLayoutParams(params);
            }
            return insets;
        });

        setContentView(root);
        attachSplashVideo(root);
        root.requestApplyInsets();

        requestNotificationPermission();
        initializeGecko();
    }

    private void attachSplashVideo(FrameLayout root) {
        VideoView video = new VideoView(this);
        video.setKeepScreenOn(true);
        splashVideoView = video;

        FrameLayout.LayoutParams splashParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        root.addView(video, splashParams);

        setSplashSystemBarsHidden(true);

        video.setOnPreparedListener(player -> {
            mainHandler.removeCallbacks(splashVideoTimeoutRunnable);
            splashPrepared = true;
            // Play the approved splash video with its original AAC soundtrack.
            player.setVolume(1.0f, 1.0f);
            // Center-crop the portrait video so it covers the entire device viewport.
            // This preserves its aspect ratio and trims only the sides on taller screens.
            video.post(() -> applySplashVideoCenterCrop(video,
                    player.getVideoWidth(), player.getVideoHeight()));
            if (splashActivityResumed && !splashFinished) {
                video.start();
                scheduleSplashBackgroundTransition();
            }
        });
        video.setOnCompletionListener(player -> finishSplashVideo(video));
        video.setOnErrorListener((player, what, extra) -> {
            Log.e(TAG, "SONORA_SPLASH_VIDEO_FAILED: what=" + what + " extra=" + extra);
            // Never replace the approved animation with the oversized static logo.
            finishSplashVideo(video);
            return true;
        });

        // If decoding never becomes ready, release the launch screen instead of hanging.
        mainHandler.postDelayed(splashVideoTimeoutRunnable, 6000);

        Uri splashUri = Uri.parse(
                "android.resource://" + getPackageName() + "/" + R.raw.sonora_splash);
        video.setVideoURI(splashUri);
    }

    /**
     * Scales the splash VideoView uniformly until it covers the full device viewport.
     * VideoView normally fits the complete frame, which can leave empty bands on
     * displays whose aspect ratio differs from the 9:16 source video. Scaling the
     * view around its center gives a center-crop effect while preserving the video
     * proportions; the root FrameLayout clips the overflow to the screen edges.
     */
    private void applySplashVideoCenterCrop(VideoView video, int videoWidth, int videoHeight) {
        if (rootLayout == null || video == null || videoWidth <= 0 || videoHeight <= 0) return;

        int viewportWidth = rootLayout.getWidth();
        int viewportHeight = rootLayout.getHeight();
        if (viewportWidth <= 0 || viewportHeight <= 0
                || video.getWidth() <= 0 || video.getHeight() <= 0) {
            return;
        }

        float videoAspect = (float) videoWidth / (float) videoHeight;
        float viewportAspect = (float) viewportWidth / (float) viewportHeight;
        float cropScale = Math.max(videoAspect / viewportAspect, viewportAspect / videoAspect);

        video.setPivotX(video.getWidth() / 2.0f);
        video.setPivotY(video.getHeight() / 2.0f);
        video.setScaleX(cropScale);
        video.setScaleY(cropScale);
    }

    private void scheduleSplashBackgroundTransition() {
        if (splashFinished || !splashPrepared || splashVideoView == null
                || !splashActivityResumed || splashBackgroundTransitionStarted) return;
        mainHandler.removeCallbacks(splashBackgroundRunnable);
        long remaining = Math.max(0,
                SPLASH_LIGHT_TRANSITION_MS - splashVideoView.getCurrentPosition());
        mainHandler.postDelayed(splashBackgroundRunnable, remaining);
    }

    private void finishSplashVideo(VideoView video) {
        if (splashFinished) return;
        splashFinished = true;
        mainHandler.removeCallbacks(splashVideoTimeoutRunnable);
        mainHandler.removeCallbacks(splashBackgroundRunnable);
        if (splashBackgroundAnimator != null) {
            splashBackgroundAnimator.cancel();
            splashBackgroundAnimator = null;
        }
        if (video != null) {
            video.setOnPreparedListener(null);
            video.setOnCompletionListener(null);
            video.setOnErrorListener(null);
            video.stopPlayback();
            if (rootLayout != null) rootLayout.removeView(video);
        }
        if (splashVideoView == video) splashVideoView = null;
        if (rootLayout != null) {
            currentSplashBackgroundColor = APP_BACKGROUND;
            rootLayout.setBackgroundColor(APP_BACKGROUND);
        }
        setSplashSystemBarsHidden(false);
    }

    private void setSplashSystemBarsHidden(boolean hidden) {
        int flags = hidden
                ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                : 0;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override
    protected void onResume() {
        super.onResume();
        splashActivityResumed = true;
        if (!splashFinished && splashPrepared && splashVideoView != null) {
            splashVideoView.start();
            scheduleSplashBackgroundTransition();
        }
    }

    @Override
    protected void onPause() {
        splashActivityResumed = false;
        mainHandler.removeCallbacks(splashBackgroundRunnable);
        if (splashBackgroundAnimator != null) {
            splashBackgroundAnimator.cancel();
            splashBackgroundAnimator = null;
            splashBackgroundTransitionStarted = false;
        }
        if (!splashFinished && splashVideoView != null) splashVideoView.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(splashVideoTimeoutRunnable);
        mainHandler.removeCallbacks(splashBackgroundRunnable);
        if (splashVideoView != null) {
            splashVideoView.stopPlayback();
            splashVideoView = null;
        }
        super.onDestroy();
    }

    private synchronized void initializeGecko() {
        if (runtime == null) {
            runtime = GeckoRuntime.create(getApplicationContext());
        }

        if (sharedSession == null) {
            GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                    .suspendMediaWhenInactive(false)
                    .build();
            sharedSession = new GeckoSession(settings);
            sharedSession.open(runtime);
        }

        sharedSession.setContentDelegate(new GeckoSession.ContentDelegate() {});
        sharedSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession session, String url) {
                Log.i(TAG, "SONORA_PAGE_START: " + url);
            }

            @Override
            public void onPageStop(GeckoSession session, boolean success) {
                if (success) {
                    Log.i(TAG, "SONORA_PAGE_LOADED");
                } else {
                    Log.e(TAG, "SONORA_PAGE_LOAD_FAILED");
                    Toast.makeText(MainActivity.this,
                            "Sonora could not load. Check your internet connection and try again.",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        sharedSession.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override
            public GeckoResult<Integer> onContentPermissionRequest(
                    GeckoSession session,
                    GeckoSession.PermissionDelegate.ContentPermission permission) {
                if (permission.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE
                        || permission.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE) {
                    String host = Uri.parse(permission.uri).getHost();
                    boolean youtubePlayer = host != null
                            && (host.equals("youtube.com") || host.endsWith(".youtube.com")
                            || host.equals("youtube-nocookie.com") || host.endsWith(".youtube-nocookie.com"));
                    if (youtubePlayer) {
                        Log.i(TAG, "SONORA_YOUTUBE_AUTOPLAY_ALLOWED: " + host);
                        return GeckoResult.fromValue(
                                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW);
                    }
                    Log.w(TAG, "SONORA_AUTOPLAY_BLOCKED_FOR_ORIGIN: " + host);
                    return GeckoResult.fromValue(
                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY);
                }
                // Leave unrelated site permissions to GeckoView's default handling.
                return null;
            }
        });
        sharedSession.setPromptDelegate(new FilePickerDelegate());
        sharedSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onCanGoBack(GeckoSession session, boolean value) {
                canGoBack = value;
            }
        });
        sharedSession.setMediaSessionDelegate(new MediaSession.Delegate() {
            @Override
            public void onActivated(GeckoSession session, MediaSession mediaSession) {
                activeMediaSession = mediaSession;
                publishMediaState();
            }

            @Override
            public void onDeactivated(GeckoSession session, MediaSession mediaSession) {
                if (activeMediaSession == mediaSession) {
                    activeMediaSession = null;
                    currentMetadata = null;
                    currentPosition = null;
                    currentArtwork = null;
                    currentPlaying = false;
                    MediaPlaybackService.scheduleStopPlayback(MainActivity.this);
                }
            }

            @Override
            public void onMetadata(GeckoSession session, MediaSession mediaSession,
                                   MediaSession.Metadata metadata) {
                if (activeMediaSession != mediaSession) return;
                currentMetadata = metadata;
                currentArtwork = null;
                if (metadata.artwork != null) {
                    metadata.artwork.getBitmap(512).accept(bitmap -> {
                        if (activeMediaSession == mediaSession) {
                            currentArtwork = bitmap;
                            publishMediaState();
                        }
                    }, error -> Log.w(TAG, "Could not decode media artwork", error));
                }
                publishMediaState();
            }

            @Override
            public void onPlay(GeckoSession session, MediaSession mediaSession) {
                if (activeMediaSession == mediaSession) {
                    currentPlaying = true;
                    publishMediaState();
                }
            }

            @Override
            public void onPause(GeckoSession session, MediaSession mediaSession) {
                if (activeMediaSession == mediaSession) {
                    currentPlaying = false;
                    publishMediaState();
                }
            }

            @Override
            public void onStop(GeckoSession session, MediaSession mediaSession) {
                if (activeMediaSession == mediaSession) {
                    currentPlaying = false;
                    // A YouTube ENDED transition can briefly report STOP before its next item activates.
                    MediaPlaybackService.scheduleStopPlayback(MainActivity.this);
                }
            }

            @Override
            public void onPositionState(GeckoSession session, MediaSession mediaSession,
                                        MediaSession.PositionState state) {
                if (activeMediaSession == mediaSession) {
                    currentPosition = state;
                    publishMediaState();
                }
            }
        });

        geckoView.setSession(sharedSession);

        // Install AdGuard without blocking the player on its filter-download/
        // database startup. A slow filter engine must never leave the app blank.
        runtime.getWebExtensionController()
                .ensureBuiltIn(ADGUARD_ASSET_URI, getString(R.string.adguard_extension_id))
                .accept(extension -> runOnUiThread(() -> {
                    if (extension == null) {
                        reportAdGuardStartupFailure("GeckoView returned no AdGuard extension");
                        return;
                    }

                    extension.setMessageDelegate(new WebExtension.MessageDelegate() {
                        @Override
                        public GeckoResult<Object> onMessage(
                                String nativeApp, Object message, WebExtension.MessageSender sender) {
                            if (!"sonora".equals(nativeApp) || !(message instanceof JSONObject)) {
                                return GeckoResult.fromValue(null);
                            }

                            JSONObject payload = (JSONObject) message;
                            String type = payload.optString("type", "");
                            if ("STARTUP_PROGRESS".equals(type)) {
                                Log.i(TAG, "SONORA_ADGUARD_PROGRESS: " + payload.optString("stage", "unknown"));
                            } else if ("FILTERING_READY".equals(type)) {
                                int rulesCount = payload.optInt("rulesCount", 0);
                                boolean filteringEnabled = payload.optBoolean("filteringEnabled", false);
                                runOnUiThread(() -> {
                                    if (rulesCount > 0 && filteringEnabled) {
                                        Log.i(TAG, "SONORA_ADGUARD_FILTERING_READY: rules=" + rulesCount);
                                    } else {
                                        Log.e(TAG, "SONORA_ADGUARD_FILTERING_INACTIVE: rules="
                                                + rulesCount + " filteringEnabled=" + filteringEnabled);
                                        Toast.makeText(MainActivity.this,
                                                "AdGuard started, but no active filtering rules were loaded.",
                                                Toast.LENGTH_LONG).show();
                                    }
                                    // Filtering becoming ready is useful telemetry, but it is
                                    // deliberately not a prerequisite for showing the player.
                                });
                            } else if ("FILTERING_FAILED".equals(type)) {
                                String error = payload.optString("error", "unknown initialization error");
                                runOnUiThread(() -> reportAdGuardStartupFailure(error));
                            }
                            return GeckoResult.fromValue(null);
                        }
                    }, "sonora");

                    Log.i(TAG, "SONORA_ADGUARD_INSTALLED: " + extension.id);
                    adGuardStartupComplete = true;
                    loadSonoraOnce();
                }), error -> runOnUiThread(() -> reportAdGuardStartupFailure(
                        error == null ? "unknown installation error" : error.getMessage())));
        runtime.getWebExtensionController()
                .ensureBuiltIn(BACKGROUND_PLAYBACK_ASSET_URI,
                        getString(R.string.background_playback_extension_id))
                .accept(extension -> runOnUiThread(() -> {
                    if (extension == null) {
                        reportBackgroundPlaybackStartupFailure("GeckoView returned no background playback extension");
                        return;
                    }
                    backgroundPlaybackStartupComplete = true;
                    Log.i(TAG, "SONORA_BACKGROUND_PLAYBACK_READY: " + extension.id);
                    loadSonoraOnce();
                }), error -> runOnUiThread(() -> reportBackgroundPlaybackStartupFailure(
                        error == null ? "unknown installation error" : error.getMessage())));
        runtime.getWebExtensionController()
                .ensureBuiltIn(MEDIA_CONTROLS_ASSET_URI,
                        getString(R.string.media_controls_extension_id))
                .accept(extension -> runOnUiThread(() -> {
                    if (extension == null) {
                        reportMediaControlsStartupFailure("GeckoView returned no media controls extension");
                        return;
                    }
                    WebExtension.MessageDelegate mediaControlsDelegate = new WebExtension.MessageDelegate() {
                        @Override
                        public void onConnect(WebExtension.Port port) {
                            mediaControlsPort = port;
                            port.setDelegate(new WebExtension.PortDelegate() {
                                @Override
                                public void onPortMessage(Object message, WebExtension.Port fromPort) {
                                    if (message instanceof JSONObject
                                            && "MEDIA_CONTROLS_READY".equals(
                                                    ((JSONObject) message).optString("type", ""))) {
                                        Log.i(TAG, "SONORA_MEDIA_CONTROLS_READY");
                                    }
                                }

                                @Override
                                public void onDisconnect(WebExtension.Port disconnectedPort) {
                                    if (mediaControlsPort == disconnectedPort) {
                                        mediaControlsPort = null;
                                    }
                                    Log.w(TAG, "SONORA_MEDIA_CONTROLS_DISCONNECTED");
                                }
                            });
                            Log.i(TAG, "SONORA_MEDIA_CONTROLS_CONNECTED");
                        }
                    };
                    sharedSession.getWebExtensionController()
                            .setMessageDelegate(extension, mediaControlsDelegate, "sonora");
                    mediaControlsStartupComplete = true;
                    Log.i(TAG, "SONORA_MEDIA_CONTROLS_INSTALLED: " + extension.id);
                    loadSonoraOnce();
                }), error -> runOnUiThread(() -> reportMediaControlsStartupFailure(
                        error == null ? "unknown installation error" : error.getMessage())));
    }

    private void reportMediaControlsStartupFailure(String reason) {
        mediaControlsStartupComplete = true;
        Log.e(TAG, "SONORA_MEDIA_CONTROLS_FAILED: " + reason);
        Toast.makeText(this,
                "Earbud controls could not connect. Playback will continue.",
                Toast.LENGTH_LONG).show();
        loadSonoraOnce();
    }

    private void reportBackgroundPlaybackStartupFailure(String reason) {
        backgroundPlaybackStartupComplete = true;
        Log.e(TAG, "SONORA_BACKGROUND_PLAYBACK_FAILED: " + reason);
        Toast.makeText(this,
                "Background playback helper could not be installed. SONORA will continue without it.",
                Toast.LENGTH_LONG).show();
        loadSonoraOnce();
    }

    private void reportAdGuardStartupFailure(String reason) {
        adGuardStartupComplete = true;
        Log.e(TAG, "SONORA_ADGUARD_FAILED: " + reason);
        Toast.makeText(this,
                "AdGuard could not start its filtering engine: " + reason,
                Toast.LENGTH_LONG).show();
        loadSonoraOnce();
    }

    private void loadSonoraOnce() {
        if (sonoraPageLoaded || sharedSession == null
                || !adGuardStartupComplete || !backgroundPlaybackStartupComplete
                || !mediaControlsStartupComplete) return;
        sonoraPageLoaded = true;
        loadSonora();
    }

    private void loadSonora() {
        if (sharedSession != null) {
            sharedSession.loadUri(getString(R.string.start_url));
        }
    }

    public static boolean dispatchMediaCommand(String command) {
        WebExtension.Port port = mediaControlsPort;
        if (port == null || command == null) return false;
        try {
            JSONObject message = new JSONObject();
            message.put("type", "MEDIA_COMMAND");
            message.put("command", command);
            port.postMessage(message);
            Log.i(TAG, "SONORA_MEDIA_COMMAND_SENT: " + command);
            return true;
        } catch (Exception error) {
            Log.w(TAG, "SONORA_MEDIA_COMMAND_SEND_FAILED: " + command, error);
            if (mediaControlsPort == port) mediaControlsPort = null;
            return false;
        }
    }

    private void publishMediaState() {
        MediaPlaybackService.updatePlayback(
                getApplicationContext(),
                activeMediaSession,
                currentMetadata,
                currentPosition,
                currentArtwork,
                currentPlaying);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION_REQUEST);
        }
    }

    @Override
    public void onBackPressed() {
        if (canGoBack && sharedSession != null) {
            sharedSession.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != FILE_PICKER_REQUEST || pendingFilePrompt == null
                || pendingFileResult == null) {
            return;
        }

        GeckoSession.PromptDelegate.FilePrompt prompt = pendingFilePrompt;
        GeckoResult<GeckoSession.PromptDelegate.PromptResponse> result = pendingFileResult;
        pendingFilePrompt = null;
        pendingFileResult = null;

        if (resultCode != Activity.RESULT_OK || data == null) {
            result.complete(prompt.dismiss());
            return;
        }

        Uri selected = data.getData();
        if (selected == null) {
            result.complete(prompt.dismiss());
            return;
        }

        try {
            if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.FOLDER) {
                result.complete(prompt.confirm(this, selected));
                return;
            }

            ClipData clip = data.getClipData();
            if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE
                    && clip != null && clip.getItemCount() > 0) {
                ArrayList<Uri> files = new ArrayList<>();
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri fileUri = copyToCacheIfNeeded(clip.getItemAt(i).getUri());
                    if (fileUri != null) files.add(fileUri);
                }
                if (files.isEmpty()) {
                    result.complete(prompt.dismiss());
                } else {
                    result.complete(prompt.confirm(this, files.toArray(new Uri[0])));
                }
            } else {
                Uri fileUri = copyToCacheIfNeeded(selected);
                result.complete(fileUri == null ? prompt.dismiss() : prompt.confirm(this, fileUri));
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not open selected audio file", e);
            result.complete(prompt.dismiss());
        }
    }

    private Uri copyToCacheIfNeeded(Uri uri) throws Exception {
        if ("file".equalsIgnoreCase(uri.getScheme())) return uri;

        ContentResolver resolver = getContentResolver();
        String displayName = "sonora-audio-" + UUID.randomUUID();
        try (Cursor cursor = resolver.query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) displayName = cursor.getString(column);
            }
        } catch (Exception ignored) {
            // Use the generated cache filename when the provider hides display names.
        }

        String safeName = displayName.replaceAll("[^a-zA-Z0-9._-]", "_");
        File directory = new File(getCacheDir(), "gecko-upload");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("Could not create upload cache");
        }
        File target = new File(directory, UUID.randomUUID() + "-" + safeName);
        try (InputStream input = resolver.openInputStream(uri);
             FileOutputStream output = new FileOutputStream(target)) {
            if (input == null) throw new IllegalStateException("Could not read selected audio file");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        return Uri.fromFile(target);
    }

    private final class FilePickerDelegate implements GeckoSession.PromptDelegate {
        @Override
        public GeckoResult<PromptResponse> onFilePrompt(GeckoSession session, FilePrompt prompt) {
            if (pendingFileResult != null && pendingFilePrompt != null) {
                pendingFileResult.complete(pendingFilePrompt.dismiss());
                pendingFileResult = null;
                pendingFilePrompt = null;
            }

            Intent picker;
            if (prompt.type == FilePrompt.Type.FOLDER) {
                picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            } else {
                picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                String[] types = prompt.mimeTypes;
                String mime = (types != null && types.length == 1) ? types[0] : "*/*";
                picker.setType(mime);
                if (types != null && types.length > 1) {
                    picker.putExtra(Intent.EXTRA_MIME_TYPES, types);
                }
                if (prompt.type == FilePrompt.Type.MULTIPLE) {
                    picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
            }

            GeckoResult<PromptResponse> result = new GeckoResult<>();
            try {
                pendingFilePrompt = prompt;
                pendingFileResult = result;
                startActivityForResult(picker, FILE_PICKER_REQUEST);
            } catch (ActivityNotFoundException e) {
                pendingFilePrompt = null;
                pendingFileResult = null;
                return GeckoResult.fromValue(prompt.dismiss());
            }
            return result;
        }
    }
}

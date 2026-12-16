package ru.tubetv.app;

import android.content.Context;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@OptIn(markerClass = UnstableApi.class)
final class PlaybackEngineFactory {
    private static SimpleCache mediaCache;

    private static synchronized SimpleCache mediaCache(Context context) {
        if (mediaCache == null) mediaCache = new SimpleCache(
                new java.io.File(context.getCacheDir(), "video_media"),
                new LeastRecentlyUsedCacheEvictor(128L * 1024L * 1024L));
        return mediaCache;
    }

    private static DataSource.Factory cachedHttp(Context context, String source, String pageUrl) {
        return new CacheDataSource.Factory().setCache(mediaCache(context))
                .setUpstreamDataSourceFactory(http(context, source, pageUrl))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    }

    static ExoPlayer create(Context context, String source, String pageUrl,
                            boolean trafficMode, int targetHeight, boolean audioOnly) {
        return create(context, source, pageUrl, trafficMode, targetHeight, audioOnly, false);
    }

    static ExoPlayer create(Context context, String source, String pageUrl,
                            boolean trafficMode, int targetHeight, boolean audioOnly,
                            boolean live) {
        DeviceCapabilities capabilities = DeviceCapabilities.get();
        boolean x86 = isX86();
        MediaCodecSelector selector = codecSelector(capabilities, x86);
        ExoPlayer player = new ExoPlayer.Builder(context)
                .setRenderersFactory(new DefaultRenderersFactory(context)
                        .setMediaCodecSelector(selector).setEnableDecoderFallback(true))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(
                        BuildConfig.MOBILE_VARIANT && !live ? cachedHttp(context, source, pageUrl)
                                : http(context, source, pageUrl)))
                .build();
        TrackSelectionParameters.Builder tracks = player.getTrackSelectionParameters().buildUpon();
        String[] video = capabilities.preferredVideoMimes(trafficMode);
        String[] audio = capabilities.preferredAudioMimes(trafficMode || audioOnly);
        if (video.length > 0) tracks.setPreferredVideoMimeTypes(video);
        if (audio.length > 0) tracks.setPreferredAudioMimeTypes(audio);
        if (audioOnly) {
            tracks.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setForceLowestBitrate(true);
        } else if (trafficMode) {
            int height = targetHeight > 0 ? targetHeight : 144;
            int width = height == 240 ? 426 : (height * 16 + 8) / 9;
            tracks.setMaxVideoSize(width, height).setForceHighestSupportedBitrate(true);
        } else if (x86 && capabilities.hardwareVideoMimes().isEmpty()) {
            tracks.setMaxVideoSize(1280, 720).setForceHighestSupportedBitrate(true);
        } else {
            tracks.setMaxVideoSize(3840, 2160).setForceHighestSupportedBitrate(true);
        }
        player.setTrackSelectionParameters(tracks.build());
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(audioOnly ? C.AUDIO_CONTENT_TYPE_MUSIC : C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        return player;
    }

    static MediaCodecSelector codecSelector(DeviceCapabilities capabilities, boolean x86) {
        return (mimeType, secure, tunneling) -> {
            List<MediaCodecInfo> available = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling);
            if (!mimeType.startsWith("video/") && !mimeType.startsWith("audio/")) return available;
            List<MediaCodecInfo> hardware = new ArrayList<>();
            for (MediaCodecInfo codec : available) {
                if (codec.hardwareAccelerated && !codec.softwareOnly) hardware.add(codec);
            }
            if (mimeType.startsWith("video/")) {
                if (capabilities.supportsHardware(mimeType) && !hardware.isEmpty())
                    return hardware;
                // Android x86 installations commonly expose only software video codecs.
                return x86 ? available : new ArrayList<>();
            }
            // Some TV hardware AAC decoders accept mono only. Audio may fall back;
            // software video is never included in the selector's result.
            List<MediaCodecInfo> ordered = new ArrayList<>(hardware);
            for (MediaCodecInfo codec : available) if (!hardware.contains(codec)) ordered.add(codec);
            return ordered;
        };
    }

    private static boolean isX86() {
        if (Build.SUPPORTED_ABIS.length == 0) return false;
        String abi = Build.SUPPORTED_ABIS[0];
        return abi.equals("x86") || abi.equals("x86_64");
    }

    static MediaItem mediaItem(String url, String mimeType) {
        MediaItem.Builder item = new MediaItem.Builder().setUri(url);
        if (mimeType != null) item.setMimeType(mimeType);
        else if (url.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (url.contains(".mpd")) item.setMimeType(MimeTypes.APPLICATION_MPD);
        return item.build();
    }

    private static DataSource.Factory http(Context context, String source, String pageUrl) {
        boolean vk = "VK VIDEO".equals(source);
        boolean vkLive = vk && VkLiveCatalog.isLivePage(pageUrl);
        boolean dzen = "ДЗЕН".equals(source);
        boolean ok = "OK".equals(source);
        boolean peerTube = PeerTubeClient.SOURCE.equals(source);
        Map<String, String> headers = peerTube ? PeerTubeClient.mediaHeaders(pageUrl) : new HashMap<>();
        if (!dzen && !peerTube) {
            String referer = vk ? (vkLive ? "https://live.vkvideo.ru/" : "https://vkvideo.ru/")
                    : ok ? OkClient.REFERER : "https://rutube.ru/";
            if (referer != null) headers.put("Referer", referer);
        }
        String userAgent = dzen ? DzenClient.USER_AGENT
                : vk ? vkUserAgent(pageUrl)
                : ok ? OkClient.USER_AGENT
                : peerTube ? PeerTubeClient.MEDIA_USER_AGENT
                : "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36";
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setConnectTimeoutMs(8_000).setReadTimeoutMs(10_000)
                .setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers);
        CookieHandler cookies = dzen ? new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
                : ScopedCookies.NONE;
        boolean proxyEnabled = NetworkProxy.load(context).type != Proxy.Type.DIRECT;
        return () -> new CookieDataSource(proxyEnabled
                ? new ProxyHttpDataSource(headers, userAgent, source) : http.createDataSource(), cookies);
    }

    static String vkUserAgent(String pageUrl) {
        return VkLiveCatalog.isLivePage(pageUrl)
                ? VkLiveCatalog.USER_AGENT : VkWebClient.USER_AGENT;
    }

    private static final class CookieDataSource implements DataSource {
        private final DataSource upstream;
        private final CookieHandler cookies;
        CookieDataSource(DataSource upstream, CookieHandler cookies) {
            this.upstream = upstream;
            this.cookies = cookies;
        }
        @Override public long open(DataSpec spec) throws IOException {
            return ScopedCookies.with(cookies, () -> upstream.open(spec));
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            return upstream.read(buffer, offset, length);
        }
        @Override public void close() throws IOException { upstream.close(); }
        @Override public Uri getUri() { return upstream.getUri(); }
        @Override public Map<String, List<String>> getResponseHeaders() { return upstream.getResponseHeaders(); }
        @Override public void addTransferListener(TransferListener listener) { upstream.addTransferListener(listener); }
    }

    private PlaybackEngineFactory() { }
}

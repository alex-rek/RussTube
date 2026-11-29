package ru.tubetv.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads currently listed channels instead of keeping stale stream IDs in the APK. */
final class RutubeTvCatalog {
    private static final String ADDRESS = "https://rutube.ru/feeds/live/";
    private static final String TV_API = "https://rutube.ru/api/v2/video/stream/tvbroadcastinfo/"
            + "?alias=all&category=1&per_page=100&tvprogramm=true&page=";
    private static final int MAX_TV_PAGES = 10;
    private static final String FILMS_ADDRESS = "https://rutube.ru/feeds/movies-serials/";
    private static final String STREAMS_ADDRESS = "https://rutube.ru/feeds/stream/";
    private static final Pattern LIVE_LINK = Pattern.compile(
            "/live/video/([0-9a-f]{32})/", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILM_LINK = Pattern.compile(
            "(?<!/live)/video/([0-9a-f]{32})/", Pattern.CASE_INSENSITIVE);

    static List<VideoItem> load() throws Exception {
        LinkedHashMap<String, VideoItem> channels = new LinkedHashMap<>();
        for (int page = 1; page <= MAX_TV_PAGES; page++) {
            try {
                JSONObject response = SearchClient.getJson(TV_API + page);
                if (response.optJSONArray("results") == null)
                    throw new Exception("RUTUBE ТВ: каталог недоступен");
                parseTvPage(response, channels);
                if (!response.optBoolean("has_next", false)) break;
            } catch (Exception error) {
                if (channels.isEmpty()) return loadPage(ADDRESS, true, false);
                break; // Keep channels already loaded if a later page fails.
            }
        }
        return new ArrayList<>(channels.values());
    }

    static void parseTvPage(JSONObject response, LinkedHashMap<String, VideoItem> channels) {
        JSONArray results = response.optJSONArray("results");
        if (results == null) return;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null || !item.optBoolean("is_livestream")) continue;
            String id = item.optString("id");
            if (!id.matches("(?i)[0-9a-f]{32}")) continue;
            JSONObject author = item.optJSONObject("author");
            String channelName = author == null ? "" : author.optString("name").trim();
            // One broadcaster can publish many distinct TV channels.
            String title = item.optString("title").trim();
            if (title.isEmpty()) title = channelName;
            if (title.isEmpty()) continue;
            String url = "https://rutube.ru/live/video/" + id + "/";
            String image = item.optString("thumbnail_url");
            VideoItem video = new VideoItem("RUTUBE", title, "", image, url, url)
                    .withChannel(author == null ? "" : author.optString("id"), channelName,
                            author == null ? "" : author.optString("site_url"), true);
            String key = id.toLowerCase(java.util.Locale.ROOT);
            if (!channels.containsKey(key)) channels.put(key, video);
        }
    }

    static List<VideoItem> movies() throws Exception {
        return loadPage(FILMS_ADDRESS, false, false);
    }

    static List<VideoItem> streams() throws Exception {
        return loadPage(STREAMS_ADDRESS, false, true);
    }

    private static List<VideoItem> loadPage(String address, boolean live,
                                            boolean activeStreamsOnly) throws Exception {
        HttpURLConnection connection = NetworkProxy.openConnection("RUTUBE", address);
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(9000);
        connection.setRequestProperty("User-Agent", OkClient.USER_AGENT);
        String html;
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("RUTUBE ТВ: HTTP " + code);
            html = BoundedHttpReader.readText(connection.getInputStream(),
                    BoundedHttpReader.PAGE_LIMIT);
        } finally {
            connection.disconnect();
        }
        List<String> ids = activeStreamsOnly ? streamIds(html)
                : live ? videoIds(html) : filmIds(html);
        if (ids.isEmpty()) return new ArrayList<>();
        return ParallelTasks.map(ids, 4, id -> {
            JSONObject root = new JSONObject();
            JSONArray results = new JSONArray();
            results.put(SearchClient.getJson("https://rutube.ru/api/video/" + id + "/"));
            root.put("results", results);
            List<VideoItem> parsed = SearchClient.parseRutube(root);
            if (parsed.isEmpty()) return null;
            VideoItem item = parsed.get(0);
            if (activeStreamsOnly && !item.isLive) return null;
            return item.withChannel(item.channelId, item.channelName, item.channelUrl,
                    live || activeStreamsOnly);
        });
    }

    static List<String> videoIds(String html) {
        return ids(html, LIVE_LINK);
    }

    static List<String> filmIds(String html) {
        return ids(html, FILM_LINK);
    }

    static List<String> streamIds(String html) {
        if (html == null) return new ArrayList<>();
        int section = html.indexOf("<section aria-label=\"Все трансляции\"");
        if (section < 0) return new ArrayList<>();
        return ids(html.substring(section), FILM_LINK);
    }

    private static List<String> ids(String html, Pattern pattern) {
        Set<String> ids = new LinkedHashSet<>();
        Matcher matcher = pattern.matcher(html == null ? "" : html.replace("\\/", "/"));
        while (matcher.find() && ids.size() < 24) ids.add(matcher.group(1));
        return new ArrayList<>(ids);
    }

    private RutubeTvCatalog() { }
}

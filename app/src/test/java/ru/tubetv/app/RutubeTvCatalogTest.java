package ru.tubetv.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;

public final class RutubeTvCatalogTest {
    @Test public void pagedTvCatalogKeepsChannelIdentityAndDeduplicates() throws Exception {
        String id = "546602986e6a424d74d594876ddb3f04";
        String row = "{\"id\":\"" + id + "\",\"title\":\"Current programme\","
                + "\"is_livestream\":true,\"thumbnail_url\":\"https://pic.rtbcdn.ru/channel.jpg\","
                + "\"author\":{\"id\":23463954,\"name\":\"Телеканал ТНТ\","
                + "\"site_url\":\"https://rutube.ru/video/person/23463954/\"}}";
        LinkedHashMap<String, VideoItem> channels = new LinkedHashMap<>();
        RutubeTvCatalog.parseTvPage(new JSONObject("{\"results\":[" + row + "]}"), channels);
        RutubeTvCatalog.parseTvPage(new JSONObject("{\"results\":[" + row + "]}"), channels);
        assertEquals(1, channels.size());
        VideoItem channel = channels.get(id);
        assertEquals("Current programme", channel.title);
        assertEquals("https://rutube.ru/live/video/" + id + "/", channel.pageUrl);
        assertEquals("23463954", channel.channelId);
        assertTrue(channel.isLive);
    }

    @Test public void extractsDistinctLiveIdsInPageOrder() {
        String first = "546602986e6a424d74d594876ddb3f04";
        String second = "afef67d151b5a607dee1ef0aa299a52c";
        String page = "<a href=\"/live/video/" + first + "/\">"
                + "<a href=\"/live/video/" + first + "/\">"
                + "<a href=\"/live\\/video\\/" + second + "/\">";
        assertEquals(Arrays.asList(first, second), RutubeTvCatalog.videoIds(page));
    }

    @Test public void extractsMovieLinksWithoutMixingLiveLinks() {
        String film = "afef67d151b5a607dee1ef0aa299a52c";
        String live = "546602986e6a424d74d594876ddb3f04";
        assertEquals(Arrays.asList(film), RutubeTvCatalog.filmIds(
                "<a href=\"/video/" + film + "/\">"
                        + "<a href=\"/live/video/" + live + "/\">"));
    }

    @Test public void streamsComeFromBroadcastSection() {
        String unrelated = "546602986e6a424d74d594876ddb3f04";
        String stream = "afef67d151b5a607dee1ef0aa299a52c";
        String page = "<a href=\"/video/" + unrelated + "/\">"
                + "<section aria-label=\"Все трансляции\">"
                + "<a href=\"/video/" + stream + "/\">";
        assertEquals(Arrays.asList(stream), RutubeTvCatalog.streamIds(page));
    }
}

package ru.tubetv.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public final class VideoActionsFollowingTest {
    private static VideoItem video(String id) {
        return new VideoItem("RUTUBE", id, "", "", "https://rutube.ru/video/" + id,
                "https://rutube.ru/video/" + id);
    }

    @Test public void nextVideoFollowsCurrentWithoutWrappingOrDuplicates() {
        VideoItem first = video("first");
        VideoItem current = video("current");
        VideoItem next = video("next");
        VideoItem last = video("last");
        List<VideoItem> section = Arrays.asList(first, current, next, next, last);

        List<VideoItem> following = VideoActions.following(current, section);
        assertEquals(Arrays.asList(next, last), following);
        assertTrue(VideoActions.following(last, section).isEmpty());
    }
}

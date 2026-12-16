package ru.tubetv.app;

import android.os.Build;

import androidx.annotation.OptIn;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.assertFalse;

/** Checks the actual codec inventory on Android x86, including software-only emulators. */
@OptIn(markerClass = UnstableApi.class)
@RunWith(AndroidJUnit4.class)
public final class X86DecoderSelectionTest {
    @Test public void h264DecoderRemainsAvailableWithoutHardwareCodec() throws Exception {
        Assume.assumeTrue(Build.SUPPORTED_ABIS.length > 0
                && Build.SUPPORTED_ABIS[0].startsWith("x86"));
        List<MediaCodecInfo> system = MediaCodecSelector.DEFAULT.getDecoderInfos(
                MimeTypes.VIDEO_H264, false, false);
        Assume.assumeFalse(system.isEmpty());
        List<MediaCodecInfo> selected = PlaybackEngineFactory.codecSelector(
                DeviceCapabilities.get(), true).getDecoderInfos(
                        MimeTypes.VIDEO_H264, false, false);
        assertFalse("x86 H.264 decoder was filtered out", selected.isEmpty());
    }
}

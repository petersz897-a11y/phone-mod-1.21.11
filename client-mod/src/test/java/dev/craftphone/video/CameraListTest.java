package dev.craftphone.video;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lists the machine's cameras and their real modes (does not open them) and what each would offer. */
class CameraListTest {
    @Test
    void listsCamerasWithoutOpeningThem() {
        assertTrue(RtcSupport.available(), RtcSupport.error());
        System.out.println("hardware encoders: " + RtcSupport.hardwareEncoders() + ", preferred codec: " + RtcSupport.preferredCodec("auto"));
        for (RtcSupport.Camera c : RtcSupport.cameras()) {
            System.out.println("camera '" + c.name() + "' modes=" + c.modes());
            System.out.println("  offers " + VideoProfile.offered(c.modes()).stream().map(VideoProfile.Choice::label).toList());
        }
    }
}

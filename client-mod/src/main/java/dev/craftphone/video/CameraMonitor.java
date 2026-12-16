package dev.craftphone.video;

import java.util.Collection;

/**
 * Notices when the camera in use goes away (unplugged, taken by another app, driver reset): the device disappears
 * from the device list, or the capture track ends. The call keeps going with voice; video stops with a warning
 * until the user picks a camera again. Pure logic, unit-tested.
 */
public final class CameraMonitor {
    public enum Status { OK, DISCONNECTED }

    private final String device;
    private Status status = Status.OK;
    private String reason;

    public CameraMonitor(String deviceDescriptor) { this.device = deviceDescriptor; }

    /** Called with the current device descriptors whenever the device list changes. Returns true if this is a new loss. */
    public boolean devicesChanged(Collection<String> present) {
        if (status == Status.DISCONNECTED || device == null || present.contains(device)) return false;
        return lost("Camera disconnected");
    }

    /** Called when the capture track ends on its own. Returns true if this is a new loss. */
    public boolean trackEnded() { return status != Status.DISCONNECTED && lost("Camera stopped delivering video"); }

    private boolean lost(String why) { status = Status.DISCONNECTED; reason = why; return true; }

    public Status status() { return status; }
    public String reason() { return reason; }
    public String device() { return device; }
}

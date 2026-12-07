#pragma once

namespace crux_uvc {

// Starts a background Linux usbdevfs isochronous UVC streaming thread.
// Duplicates usbFd and pipeFd internally so callers may close their FDs immediately.
// Writes framed payloads [uint32_le length][bytes...] to pipeFd.
// Returns 0 on success, negative error code on failure.
int startIsocStream(int usbFd, int pipeFd, int vsIface, int altSetting,
                    int epAddr, int maxPktSize, int isMjpeg);

// Stops any active isochronous stream, resets alt-setting to 0, and joins the worker thread.
void stopIsocStream();

}  // namespace crux_uvc

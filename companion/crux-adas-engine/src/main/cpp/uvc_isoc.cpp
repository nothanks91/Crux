#include "uvc_isoc.h"

#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#include <atomic>
#include <mutex>
#include <thread>
#include <vector>

#define UVC_TAG "CruxUvcIsoc"
#define ULOGI(...) __android_log_print(ANDROID_LOG_INFO, UVC_TAG, __VA_ARGS__)
#define ULOGW(...) __android_log_print(ANDROID_LOG_WARN, UVC_TAG, __VA_ARGS__)
#define ULOGE(...) __android_log_print(ANDROID_LOG_ERROR, UVC_TAG, __VA_ARGS__)

namespace crux_uvc {

namespace {

constexpr int kNumUrbs = 8;
constexpr int kPktsPerUrb = 16;
constexpr size_t kMaxFrameBytes = 768 * 1024;

struct IsocSession {
    std::mutex mu;
    std::atomic<bool> running{false};
    std::thread worker;
};

IsocSession gIsoc;

bool writeAll(int fd, const uint8_t* data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = write(fd, data + sent, len - sent);
        if (n > 0) {
            sent += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

bool emitFrame(int pipeFd, const uint8_t* data, size_t len, bool isMjpeg) {
    if (len == 0 || len > kMaxFrameBytes) return true;
    if (isMjpeg) {
        if (len < 128 || data[0] != 0xFF || data[1] != 0xD8) return true;
    }
    uint8_t hdr[4] = {
            static_cast<uint8_t>(len & 0xFF),
            static_cast<uint8_t>((len >> 8) & 0xFF),
            static_cast<uint8_t>((len >> 16) & 0xFF),
            static_cast<uint8_t>((len >> 24) & 0xFF)
    };
    if (!writeAll(pipeFd, hdr, 4)) return false;
    return writeAll(pipeFd, data, len);
}

void runIsocLoop(int usbFd, int pipeFd, int vsIface, int altSetting,
                 int epAddr, int maxPktSize, bool isMjpeg) {
    signal(SIGPIPE, SIG_IGN);

    // Select the isochronous alternate setting on the VideoStreaming interface.
    struct usbdevfs_setinterface setIntf {};
    setIntf.interface = static_cast<unsigned int>(vsIface);
    setIntf.altsetting = static_cast<unsigned int>(altSetting);
    if (ioctl(usbFd, USBDEVFS_SETINTERFACE, &setIntf) < 0) {
        ULOGE("USBDEVFS_SETINTERFACE iface=%d alt=%d failed: errno=%d (%s)",
              vsIface, altSetting, errno, strerror(errno));
        close(pipeFd);
        close(usbFd);
        gIsoc.running.store(false);
        return;
    }
    ULOGI("ISOC started: iface=%d alt=%d ep=0x%02x pkt=%d mjpeg=%d",
          vsIface, altSetting, epAddr, maxPktSize, isMjpeg ? 1 : 0);

    const size_t urbStructSize =
            sizeof(struct usbdevfs_urb) + kPktsPerUrb * sizeof(struct usbdevfs_iso_packet_desc);
    const size_t urbBufSize = static_cast<size_t>(kPktsPerUrb) * static_cast<size_t>(maxPktSize);

    std::vector<struct usbdevfs_urb*> urbs(kNumUrbs, nullptr);
    std::vector<uint8_t*> buffers(kNumUrbs, nullptr);
    int submitted = 0;

    for (int i = 0; i < kNumUrbs; ++i) {
        auto* urb = static_cast<struct usbdevfs_urb*>(calloc(1, urbStructSize));
        auto* buf = static_cast<uint8_t*>(malloc(urbBufSize));
        if (!urb || !buf) {
            free(urb);
            free(buf);
            break;
        }
        urb->type = USBDEVFS_URB_TYPE_ISO;
        urb->endpoint = static_cast<unsigned char>(epAddr & 0xFF);
        urb->flags = USBDEVFS_URB_ISO_ASAP;
        urb->buffer = buf;
        urb->buffer_length = static_cast<int>(urbBufSize);
        urb->number_of_packets = kPktsPerUrb;
        urb->usercontext = reinterpret_cast<void*>(static_cast<uintptr_t>(i));
        for (int p = 0; p < kPktsPerUrb; ++p) {
            urb->iso_frame_desc[p].length = static_cast<unsigned int>(maxPktSize);
        }
        if (ioctl(usbFd, USBDEVFS_SUBMITURB, urb) < 0) {
            ULOGW("USBDEVFS_SUBMITURB #%d failed: errno=%d (%s)", i, errno, strerror(errno));
            free(urb);
            free(buf);
            break;
        }
        urbs[i] = urb;
        buffers[i] = buf;
        ++submitted;
    }

    if (submitted == 0) {
        ULOGE("No ISOC URBs could be submitted");
        setIntf.altsetting = 0;
        ioctl(usbFd, USBDEVFS_SETINTERFACE, &setIntf);
        close(pipeFd);
        close(usbFd);
        gIsoc.running.store(false);
        return;
    }

    std::vector<uint8_t> frameBuf(kMaxFrameBytes);
    size_t frameLen = 0;
    int lastFid = -1;
    bool frameBroken = false;
    int idlePolls = 0;

    struct pollfd pfd {};
    pfd.fd = usbFd;
    pfd.events = POLLOUT;

    while (gIsoc.running.load()) {
        int pr = poll(&pfd, 1, 250);
        if (pr < 0) {
            if (errno == EINTR) continue;
            ULOGW("poll error: errno=%d", errno);
            break;
        }
        if (pr == 0) {
            if (++idlePolls > 40) {
                ULOGW("ISOC poll timeout (10s with no packets)");
                break;
            }
            continue;
        }
        idlePolls = 0;

        if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
            ULOGW("USB device disconnected (revents=0x%x)", pfd.revents);
            break;
        }

        while (gIsoc.running.load()) {
            struct usbdevfs_urb* reaped = nullptr;
            int rr = ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped);
            if (rr < 0) {
                if (errno == EAGAIN) break;
                if (errno == ENODEV || errno == ESHUTDOWN) {
                    gIsoc.running.store(false);
                }
                break;
            }
            if (!reaped) break;

            const auto* base = static_cast<const uint8_t*>(reaped->buffer);
            bool pipeAlive = true;

            for (int p = 0; p < reaped->number_of_packets && pipeAlive; ++p) {
                const auto& desc = reaped->iso_frame_desc[p];
                if (desc.status != 0 || desc.actual_length < 2) continue;
                const uint8_t* pkt = base + static_cast<size_t>(p) * static_cast<size_t>(maxPktSize);
                uint32_t pktLen = desc.actual_length;
                uint32_t hdrLen = pkt[0];
                if (hdrLen < 2 || hdrLen > 12 || hdrLen > pktLen) continue;

                uint8_t bfh = pkt[1];
                int fid = bfh & 0x01;
                bool eof = (bfh & 0x02) != 0;
                bool err = (bfh & 0x40) != 0;

                if (lastFid != -1 && fid != lastFid) {
                    if (!frameBroken && frameLen > 0) {
                        pipeAlive = emitFrame(pipeFd, frameBuf.data(), frameLen, isMjpeg);
                    }
                    frameLen = 0;
                    frameBroken = false;
                }
                lastFid = fid;

                if (err) {
                    frameLen = 0;
                    frameBroken = true;
                    continue;
                }

                size_t payloadLen = pktLen - hdrLen;
                if (!frameBroken && payloadLen > 0) {
                    if (frameLen + payloadLen <= kMaxFrameBytes) {
                        memcpy(frameBuf.data() + frameLen, pkt + hdrLen, payloadLen);
                        frameLen += payloadLen;
                    } else {
                        frameLen = 0;
                        frameBroken = true;
                    }
                }

                if (eof) {
                    if (!frameBroken && frameLen > 0) {
                        pipeAlive = emitFrame(pipeFd, frameBuf.data(), frameLen, isMjpeg);
                    }
                    frameLen = 0;
                    frameBroken = false;
                }
            }

            if (!pipeAlive) {
                gIsoc.running.store(false);
                break;
            }

            // Resubmit URB for continuous streaming
            for (int p = 0; p < reaped->number_of_packets; ++p) {
                reaped->iso_frame_desc[p].length = static_cast<unsigned int>(maxPktSize);
                reaped->iso_frame_desc[p].actual_length = 0;
                reaped->iso_frame_desc[p].status = 0;
            }
            if (ioctl(usbFd, USBDEVFS_SUBMITURB, reaped) < 0) {
                if (errno == ENODEV || errno == ESHUTDOWN) {
                    gIsoc.running.store(false);
                    break;
                }
            }
        }
    }

    // Discard all in-flight URBs and reap them before freeing buffers
    for (int i = 0; i < kNumUrbs; ++i) {
        if (urbs[i]) ioctl(usbFd, USBDEVFS_DISCARDURB, urbs[i]);
    }
    for (int i = 0; i < submitted; ++i) {
        struct usbdevfs_urb* reaped = nullptr;
        if (ioctl(usbFd, USBDEVFS_REAPURBNDELAY, &reaped) < 0 && errno == EAGAIN) {
            break;
        }
    }

    setIntf.altsetting = 0;
    ioctl(usbFd, USBDEVFS_SETINTERFACE, &setIntf);

    for (int i = 0; i < kNumUrbs; ++i) {
        free(urbs[i]);
        free(buffers[i]);
    }
    close(pipeFd);
    close(usbFd);
    gIsoc.running.store(false);
    ULOGI("ISOC stream stopped");
}

}  // namespace

int startIsocStream(int usbFd, int pipeFd, int vsIface, int altSetting,
                    int epAddr, int maxPktSize, int isMjpeg) {
    stopIsocStream();
    if (usbFd < 0 || pipeFd < 0 || altSetting <= 0 || maxPktSize <= 0 || maxPktSize > 8192) {
        return -1;
    }
    int dupUsb = dup(usbFd);
    int dupPipe = dup(pipeFd);
    if (dupUsb < 0 || dupPipe < 0) {
        if (dupUsb >= 0) close(dupUsb);
        if (dupPipe >= 0) close(dupPipe);
        return -2;
    }

    std::lock_guard<std::mutex> lock(gIsoc.mu);
    gIsoc.running.store(true);
    gIsoc.worker = std::thread(runIsocLoop, dupUsb, dupPipe, vsIface, altSetting,
                               epAddr, maxPktSize, isMjpeg != 0);
    return 0;
}

void stopIsocStream() {
    gIsoc.running.store(false);
    std::lock_guard<std::mutex> lock(gIsoc.mu);
    if (gIsoc.worker.joinable()) {
        gIsoc.worker.join();
    }
}

}  // namespace crux_uvc

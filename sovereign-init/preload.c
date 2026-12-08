/*
 * Sovereign preload — LD_PRELOAD interposer for attempt 60 (2SI devices).
 *
 * On a two-stage-init device (Pixel 7, Android 13+), the SELinux policy is
 * compiled and loaded by the *second-stage* /system/bin/init (dynamically
 * linked) via libselinux's security_load_policy(). We interpose that symbol:
 * our init sets LD_PRELOAD to this .so so it loads into second-stage init,
 * and here we catch the compiled policy at load time.
 *
 * INCREMENT 1 (this build): PROVE the hook fires — log when the library
 * loads (and in which process) and when security_load_policy is called
 * (with the policy length), then call the real function and return. No
 * patching yet; that's increment 2 (hand the buffer to the monitor, which
 * runs policypatch and reloads the patched policy).
 *
 * Our own code. The technique (LD_PRELOAD on security_load_policy) is
 * public; this implementation is ours.
 */
#define _GNU_SOURCE
#include <unistd.h>
#include <fcntl.h>
#include <string.h>
#include <stdlib.h>
#include <dlfcn.h>
#include <stddef.h>

static void kmsg(const char *s, const char *extra, size_t extra_len)
{
    int fd = open("/dev/kmsg", O_WRONLY | O_CLOEXEC);
    if (fd < 0)
        return;
    (void)write(fd, s, strlen(s));
    if (extra && extra_len)
        (void)write(fd, extra, extra_len);
    (void)write(fd, "\n", 1);
    close(fd);
}

/* Drop a marker file (kmsg-independent proof the hook ran). */
static void marker(const char *path, const char *data, size_t len)
{
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd >= 0) { if (data && len) (void)write(fd, data, len); close(fd); }
}

__attribute__((constructor)) static void sov_ctor(void)
{
    /* Which process did we load into? (expect the policy-loading init stage) */
    char cmd[256];
    int c = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
    int n = 0;
    if (c >= 0) {
        n = (int)read(c, cmd, sizeof(cmd) - 1);
        close(c);
    }
    for (int i = 0; i < n; i++)
        if (cmd[i] == '\0')
            cmd[i] = ' ';
    marker("/dev/sov_preload_loaded", (n > 0 ? cmd : "?"), (n > 0 ? (size_t)n : 1));
    kmsg("<6>[sovereign] preload: loaded into: ", (n > 0 ? cmd : "?"),
         (n > 0 ? (size_t)n : 1));
}

/* libselinux: int security_load_policy(const void *data, size_t len); */
int security_load_policy(void *data, size_t len)
{
    char num[32];
    int ln = 0;
    size_t v = len;
    char tmp[32];
    int t = 0;
    if (v == 0) {
        num[ln++] = '0';
    } else {
        while (v) { tmp[t++] = (char)('0' + (v % 10)); v /= 10; }
        while (t) num[ln++] = tmp[--t];
    }
    marker("/dev/sov_intercept_len", num, (size_t)ln);
    kmsg("<6>[sovereign] preload: security_load_policy intercepted, len=", num,
         (size_t)ln);

    int (*real)(void *, size_t) =
        (int (*)(void *, size_t))dlsym(RTLD_NEXT, "security_load_policy");
    if (!real) {
        kmsg("<3>[sovereign] preload: dlsym(security_load_policy) failed", NULL, 0);
        return -1;
    }
    /* Increment 1: just pass through so boot proceeds normally. */
    return real(data, len);
}

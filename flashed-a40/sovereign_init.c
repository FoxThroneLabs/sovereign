/*
 * Sovereign init — attempt 60 first-stage shim (our own code).
 *
 * Placed as /init inside a patched init_boot ramdisk; the kernel runs us as
 * PID 1. We do a little setup then hand off to the real Android init (renamed
 * to /init.real at repack), which does all first/second-stage work.
 *
 * ATTEMPT-60 INTERCEPTION — the precompiled-sepolicy bind (what actually works
 * on this device, a 2SI / system-as-root Android 17 target):
 *
 *   The SELinux policy is loaded exactly ONCE, by the dynamic
 *   /system/bin/init "selinux_setup" stage, from a FILE on disk
 *   (/odm/etc/selinux/precompiled_sepolicy on the fast path). The loaded
 *   policy then denies load_policy to every domain, so there is no second
 *   chance to reload at runtime. LD_PRELOAD cannot reach that stage either:
 *   init rebuilds its environment before selinux_setup runs, dropping any
 *   inherited LD_PRELOAD.
 *
 *   So we do what Magisk does on 2SI: get OUR policy loaded at that single
 *   load. We carry an A.37-patched copy of the stock precompiled_sepolicy
 *   (embedded below), drop it to /dev (which survives the switch-root because
 *   a monitor child keeps re-dropping it), and BIND-MOUNT it over
 *   /odm/etc/selinux/precompiled_sepolicy after the real init mounts /odm but
 *   before selinux_setup reads it. A bind mount is a namespace operation, so
 *   it works over a read-only, AVB-verified partition without touching the
 *   backing bytes — init simply reads our file instead. The policy's own
 *   plat/vendor hash sidecars are untouched, so init still takes the fast
 *   (precompiled) path and loads our bound file directly.
 *
 * DAEMON LAUNCH (attempt 60, step 2) — rc injection:
 *
 *   To get sovereignd running in its own SELinux domain, we need the real
 *   init to START it as a service. The real init builds its service table by
 *   parsing *.rc files from /system/etc/init, /vendor/etc/init, etc. in
 *   SECOND stage (LoadBootScripts) — which runs LATER than the first-stage
 *   selinux_setup we already beat with the policy bind, so the rc race has
 *   more margin. Same trick as the policy bind: the monitor reads an existing
 *   *.rc through /proc/1/root, writes an augmented copy (original bytes +
 *   our stanza) into /dev, copies the original's SELinux label onto it, and
 *   BIND-MOUNTS our copy over the original before init parses it. init then
 *   reads original+ours; every stock service is preserved, ours is added.
 *
 *   RESCUE GATE (tiered design, 2026-12-09): the daemon (rescue.rs) owns ALL
 *   bootloop tiering — it counts boots, trips Stage 1 (modules off, root kept)
 *   then Stage 2 (root off, rescue-only daemon still reachable for the app to
 *   re-enable), and resets on a healthy boot. So init ALWAYS arms both the
 *   policy bind AND the daemon (the rescue-only daemon must run so tiering
 *   advances and the app can re-arm); init no longer reads boot_count or the
 *   degraded flag. The one remaining init-level skip is the NUCLEAR volume-key
 *   escape (hold a volume key at boot → no daemon at all), a separate increment.
 *
 * THE ONE INVARIANT: always hand off. Any failure still execs the real init,
 * so a broken Sovereign degrades to "boots without Sovereign", never a brick.
 * The monitor is a detached best-effort child; the parent hands off at once.
 *
 * Static, x86_64 for the Cuttlefish VM proof; arm64 build for the phone.
 */
#define _GNU_SOURCE
#include <stdio.h>
#include <unistd.h>
#include <fcntl.h>
#include <string.h>
#include <stdlib.h>
#include <errno.h>
#include <sys/stat.h>
#include <sys/mount.h>
#include <sys/xattr.h>

#include "sepolicy_data.h" /* unsigned char sov_sepolicy[]; unsigned int sov_sepolicy_len; */
#include "sovereignd_data.h" /* unsigned char sov_daemon[]; unsigned int sov_daemon_len; */
#include "su_data.h" /* unsigned char sov_su[]; unsigned int sov_su_len; (the su shim) */

#define POLICY_SRC   "/dev/sov_sepolicy"
#define POLICY_TMP   "/dev/.sov_sepolicy.tmp"
/* Reach the REAL /odm through PID 1's current root. Our monitor child keeps
 * the old initramfs root after the real init's switch_root, so a bare
 * "/odm/..." path resolves into the wrong (empty) tree. /proc/1/root is a
 * procfs magic symlink to PID 1's live root; traversing it lands on the real,
 * mounted /odm while we stay in the shared mount namespace, so a bind here is
 * visible to the selinux_setup stage that reads the policy. */
/* Override at build time with -DPOLICY_TGT='"..."'. The Cuttlefish VM loads
 * policy from /odm; the Pixel 7 (panther) loads it from /vendor. Default to
 * the panther path since that is the live device target. */
#ifndef POLICY_TGT
#define POLICY_TGT   "/proc/1/root/vendor/etc/selinux/precompiled_sepolicy"
#endif
#define MARK_BOUND   "/dev/sov_policy_bound"
#define MARK_ERR     "/dev/sov_policy_err"

/* --- rc injection (daemon launch) --- */
/* Our augmented copy of an existing *.rc lives in /dev (survives switch-root
 * the same way the policy source does). */
#define RC_SRC       "/dev/.sov_inject.rc"
#define RC_SRC_TMP   "/dev/.sov_inject.rc.tmp"
/* The existing *.rc we augment, reached through PID 1's live root. Must be a
 * file the real init parses in LoadBootScripts. Override per target at build
 * time. Default is a panther vendor rc; the Cuttlefish build overrides it. */
#ifndef RC_TGT
#define RC_TGT       "/proc/1/root/vendor/etc/init/init.panther.rc"
#endif
/* ATTEMPT 61: there is NO init.panther.rc on CP4A.261205.008.B2 (gs201 uses
 * per-HAL rc files; the main rc is /system/etc/init/hw/init.rc), so the single
 * hardcoded RC_TGT above never opened and the service never registered. Resolve
 * the target at RUNTIME from this candidate list (first that open()s wins), so
 * ONE binary works on both Cuttlefish and panther. We only APPEND our stanza to
 * the chosen file (its original bytes + SELinux label are preserved), so
 * augmenting a HAL rc is safe. All candidates live in /vendor/etc/init, which
 * init imports in second stage AFTER /vendor mounts -- the same winnable window
 * the CF proof used -- not /system/etc/init/hw/init.rc (parsed too early to
 * beat). -DRC_TGT still works: it is tried first. */
static const char *const RC_TGT_CANDIDATES[] = {
    RC_TGT,                                                                   /* build-time override / legacy */
    "/proc/1/root/vendor/etc/init/init.cutf_cvm.rc",                          /* Cuttlefish device rc */
    "/proc/1/root/vendor/etc/init/citadeld.rc",                               /* Pixel Titan M2 (gs101/201/zuma) */
    "/proc/1/root/vendor/etc/init/android.hardware.health-service.gs201.rc",  /* gs201 (panther/cheetah) */
    "/proc/1/root/vendor/etc/init/cbd.rc",                                    /* Pixel modem */
    NULL,
};
/* The resolved rc target, set by build_inject_rc() on first success and reused
 * for the bind. Empty until resolved. */
static char g_rc_tgt[256];
#define MARK_RC_TARGET "/dev/sov_rc_target"
/* The stanza we append. INCREMENT 1 (mechanism proof): just set a world-
 * readable property from init so a root-free getprop confirms init parsed our
 * injected bytes. The real sovereignd service stanza replaces this in the next
 * increment. Keep a leading newline so we never glue onto the last line. */
#ifndef RC_INJECT
#define RC_INJECT    "\n# --- sovereign (injected) ---\n" \
                     "service sovereignd /dev/sov/sovereignd --socket @sovereignd --token-file /dev/sovereign/token --state-dir /dev/sovstate\n" \
                     "    class late_start\n" \
                     "    user root\n" \
                     "    group root\n" \
                     "    seclabel u:r:sovereignd:s0\n" \
                     "on property:sys.boot_completed=1\n" \
                     "    start sovereignd\n"
#endif

/* --- daemon staging --- */
/* The real init execs the daemon for the injected service. It must exec from a
 * filesystem that is NOT nosuid, or the init->sovereignd domain transition is
 * refused with `nosuid_transition` (process2) -- and /dev itself is mounted
 * nosuid. So the monitor mounts its OWN small tmpfs at /dev/sov (mount flags
 * clear: exec- and suid-capable) and, via the `context=` mount option, forces
 * every inode in it to sovereignd_exec. That one option both (a) labels the
 * binary sovereignd_exec so init's exec type_transitions into the sovereignd
 * domain (policy A.1/A.37: init->sovereignd_exec execute + type_transition) and
 * (b) is immune to init's /dev restorecon (superblock-fixed label), which was
 * clobbering a plain setxattr back to tmpfs. The mount lives in the shared mount
 * namespace, so real init (PID 1) sees it. Token is dropped alongside. */
#define SOV_MNT      "/proc/1/root/dev/sov" /* exec mount in real init's /dev */
#define SOV_MNT_DATA "mode=0755,context=u:object_r:sovereignd_exec:s0"
#define DAEMON_DST   "/proc/1/root/dev/sov/sovereignd"
#define DAEMON_TMP   "/proc/1/root/dev/sov/.sovereignd.tmp"
/* Token + su shim live in the PUBLIC SHARE mount (SHARE_MNT, below), labelled
 * system_file so clients can reach them: the daemon reads the token, and so do
 * its clients (shell uid 2000, untrusted_app) -- all three have read+open on
 * system_file:file and search on system_file:dir (verified via policypatch
 * query on A.38). The token is world-READABLE by design (0444): the real gate
 * is the daemon's SO_PEERCRED check (peer uid must be 0 or 2000), so a readable
 * token grants nothing to an ordinary app that cannot pass that uid check.
 * Written by the monitor in the permissive early window, so system_file needs
 * no self:filesystem associate rule (that rung, A.38, is only for the daemon's
 * RUNTIME writes into the vold_data_file state mount, under Enforcing). */
#define TOKEN_DST    "/proc/1/root/dev/sovereign/token"
/* The daemon's writable state dir. A.37 models sovereignd on vold and grants it
 * create/read/write on *vold_data_file* (dir+file). So the monitor mounts a
 * tmpfs at /dev/sovstate with context=vold_data_file -- the exact type A.37
 * already lets sovereignd own, under /dev (which it can search: tmpfs/device
 * dir search are granted), sidestepping /data traversal entirely. pidfile,
 * daemon.log and rescue state live here. NOTE this tmpfs is EPHEMERAL (per-boot);
 * persistent state (/data/misc/vold/sovereign on vold_data_file, which needs the
 * /data->/data/misc->vold traversal grants) is a later rung.
 *
 * SOCKET: the service binds an ABSTRACT unix socket (--socket @sovereignd), NOT
 * a filesystem socket. Confirmed from A.37 (policypatch query): a daemon domain
 * may NOT create a sock_file (sovereignd->vold_data_file:sock_file = NO ALLOW),
 * so a filesystem socket at <state-dir>/sovereignd.sock fails bind -> exit(1).
 * The abstract socket needs no fs node and only self unix_stream_socket
 * (create/bind/listen/accept), which A.37 grants in full. Clients reach it via
 * connectto on sovereignd:unix_stream_socket (the A.37 connectto legs). */
#define STATE_MNT      "/proc/1/root/dev/sovstate"
#define STATE_MNT_DATA "mode=0770,context=u:object_r:vold_data_file:s0"
/* Public share mount: holds the per-boot token and the su shim, labelled
 * system_file (context=) so clients can READ the token and EXECUTE su -- shell
 * execs system_file binaries (execute_no_trans) and both shell + untrusted_app
 * read system_file. Mounted exec-capable (no MS_NOEXEC) so su can run; the
 * context= label is superblock-fixed, immune to init's /dev restorecon. All
 * writes here are the monitor's (permissive early window). The su shim is
 * invoked by full path (/dev/sovereign/su) -- systemless, no /system overlay. */
#define SHARE_MNT      "/proc/1/root/dev/sovereign"
#define SHARE_MNT_DATA "mode=0755,context=u:object_r:system_file:s0"
#define SU_DST         "/proc/1/root/dev/sovereign/su"
#define SU_TMP         "/proc/1/root/dev/sovereign/.su.tmp"
#ifndef DAEMON_LABEL
#define DAEMON_LABEL "u:object_r:sovereignd_exec:s0"
#endif
#define MARK_DAEMON  "/dev/sov_daemon_staged"
#define MARK_DAEMON_ERR "/dev/sov_daemon_err"
/* Rescue-gate state, via PID 1's live root (the rescue guard owns these;
 * daemon rescue.rs: PRIMARY_DIR=/metadata/sovereign). */
#define RESCUE_DEGRADED "/proc/1/root/metadata/sovereign/degraded"
#define RESCUE_COUNTER  "/proc/1/root/metadata/sovereign/boot_count"
#define RESCUE_TRIP     3
#define MARK_RC_INJECTED "/dev/sov_rc_injected"
#define MARK_RC_SKIPPED  "/dev/sov_rc_skipped"
#define MARK_RC_ERR      "/dev/sov_rc_err"

static void kmsg(const char *s)
{
    int fd = open("/dev/kmsg", O_WRONLY | O_CLOEXEC);
    if (fd >= 0) {
        (void)write(fd, s, strlen(s));
        close(fd);
    }
}

/* Drop a tiny marker file (kmsg-independent proof, readable after boot). */
static void marker(const char *path, const char *data)
{
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd >= 0) {
        if (data)
            (void)write(fd, data, strlen(data));
        close(fd);
    }
}

/* Marker with a decimal integer payload. */
static void marker_num(const char *path, long v)
{
    char b[24];
    int n = 0;
    char t[24]; int tn = 0;
    if (v < 0) { b[n++] = '-'; v = -v; }
    if (v == 0) b[n++] = '0';
    else { while (v) { t[tn++] = (char)('0' + v % 10); v /= 10; }
           while (tn) b[n++] = t[--tn]; }
    b[n++] = '\n'; b[n] = 0;
    marker(path, b);
}

/* Write the embedded A.37 policy atomically (tmp + rename) so a reader never
 * sees a partial file. Returns 0 on success. */
static int write_policy_once(void)
{
    int fd = open(POLICY_TMP, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd < 0)
        return -1;
    size_t off = 0;
    while (off < sov_sepolicy_len) {
        ssize_t w = write(fd, sov_sepolicy + off, sov_sepolicy_len - off);
        if (w <= 0) { close(fd); return -1; }
        off += (size_t)w;
    }
    close(fd);
    return rename(POLICY_TMP, POLICY_SRC);
}

/* Stage the embedded sovereignd into PID 1's live /dev, labeled sovereignd_exec
 * so init's exec of it transitions into the sovereignd domain. Atomic (tmp +
 * rename). Returns 0 once /proc/1/root/dev is writable (real init's /dev up),
 * -1 before that. Best-effort; never blocks the handoff. */
static int write_daemon_once(void)
{
    static int mounted = 0;
    if (!mounted) {
        /* real init's /dev must be up and writable first */
        if (mkdir(SOV_MNT, 0755) != 0 && errno != EEXIST)
            return -1;
        errno = 0;
        /* flags: no MS_NOSUID / MS_NOEXEC -> the transition is permitted. */
        if (mount("sovereign", SOV_MNT, "tmpfs", MS_NOATIME, SOV_MNT_DATA) != 0
            && errno != EBUSY)
            return -1;
        /* the daemon's writable state dir, labelled vold_data_file */
        if (mkdir(STATE_MNT, 0770) != 0 && errno != EEXIST)
            return -1;
        errno = 0;
        if (mount("sovereignstate", STATE_MNT, "tmpfs", MS_NOATIME,
                  STATE_MNT_DATA) != 0 && errno != EBUSY)
            return -1;
        /* the public share dir (token + su shim), labelled system_file */
        if (mkdir(SHARE_MNT, 0755) != 0 && errno != EEXIST)
            return -1;
        errno = 0;
        /* exec-capable (no MS_NOEXEC): clients run /dev/sovereign/su */
        if (mount("sovereignshare", SHARE_MNT, "tmpfs", MS_NOATIME,
                  SHARE_MNT_DATA) != 0 && errno != EBUSY)
            return -1;
        mounted = 1;
    }
    int fd = open(DAEMON_TMP, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0755);
    if (fd < 0)
        return -1;
    size_t off = 0;
    while (off < sov_daemon_len) {
        ssize_t w = write(fd, sov_daemon + off, sov_daemon_len - off);
        if (w <= 0) { close(fd); return -1; }
        off += (size_t)w;
    }
    close(fd);
    /* The context= mount already labels every inode sovereignd_exec; this
     * setxattr is a harmless belt-and-braces no-op on such a mount. */
    (void)setxattr(DAEMON_TMP, "security.selinux", DAEMON_LABEL,
                   strlen(DAEMON_LABEL) + 1, 0);
    if (rename(DAEMON_TMP, DAEMON_DST) != 0)
        return -1;

    /* Stage the su shim on the public share mount (system_file, 0755). Clients
     * invoke it by full path; it reads the token (same mount) and connects to
     * @sovereignd. Best-effort: a su staging failure must not abort the daemon. */
    int sfd = open(SU_TMP, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0755);
    if (sfd >= 0) {
        size_t so = 0;
        int ok = 1;
        while (so < sov_su_len) {
            ssize_t w = write(sfd, sov_su + so, sov_su_len - so);
            if (w <= 0) { ok = 0; break; }
            so += (size_t)w;
        }
        close(sfd);
        if (ok)
            (void)rename(SU_TMP, SU_DST);
        else
            (void)unlink(SU_TMP);
    }
    return 0;
}

/* Drop a per-boot auth token (hex, matches core-module/service.sh format) next
 * to the daemon so the injected service can hand it --token-file. Once only. */
/* Returns 0 when the token exists (already, or newly written), -1 when it
 * could not be produced THIS attempt (urandom or the dest not ready yet) so
 * the caller retries next monitor iteration. Single-shot staging raced /dev
 * setup: urandom could be absent at the one instant we tried, leaving the
 * daemon with no token forever (it then loops "token file missing"). */
static int write_token_once(void)
{
    if (access(TOKEN_DST, F_OK) == 0)
        return 0;
    unsigned char t[32];
    /* The monitor's own /dev (initramfs) has no urandom after switch_root;
     * read the REAL init's urandom via /proc/1/root. urandom never blocks. */
    int r = open("/proc/1/root/dev/urandom", O_RDONLY | O_CLOEXEC);
    if (r < 0)
        return -1;
    ssize_t n = read(r, t, sizeof(t));
    close(r);
    if (n <= 0)
        return -1;
    static const char H[] = "0123456789abcdef";
    char hex[65];
    for (int i = 0; i < 32; i++) {
        hex[i * 2]     = H[(t[i] >> 4) & 0xf];
        hex[i * 2 + 1] = H[t[i] & 0xf];
    }
    hex[64] = 0;
    /* 0444: world-readable by design -- clients need it, and SO_PEERCRED (not
     * token secrecy) is the daemon's real access gate. */
    int o = open(TOKEN_DST, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0444);
    if (o < 0)
        return -1;
    int ok = (write(o, hex, 64) == 64);
    close(o);
    if (!ok) { (void)unlink(TOKEN_DST); return -1; }
    return 0;
}

/* Rescue gate: should we arm the daemon this boot? Returns 1 = arm (proceed
 * with rc injection), 0 = skip (boot with NO daemon at all this boot).
 *
 * TIERED-DESIGN REVERSAL (2026-12-09): the daemon now owns ALL bootloop
 * tiering. It increments boot_count at startup, trips Stage 1 (`degraded`,
 * modules off, root kept) at 3 failed boots, escalates to Stage 2
 * (`hard_degraded`, root off, rescue-only daemon still reachable) after 3 more,
 * and resets the counter on any healthy boot. For that machine to advance -- and
 * for the app to read `status` and re-enable root -- THE DAEMON MUST RUN EVERY
 * BOOT, including when degraded/hard_degraded. So init must ALWAYS arm it.
 *
 * This is the deliberate revert of increment-1's counter/degraded skip: init
 * reading boot_count>=3 or the degraded flag and NOT arming the daemon would
 * stop the counter from ever incrementing (daemon owns the increment) and leave
 * the rescue-only daemon unreachable, breaking both tiering and the app's
 * re-arm. Init no longer touches boot_count or the degraded/hard_degraded flags
 * at all -- those belong to the daemon (see daemon/src/rescue.rs).
 *
 * The ONLY remaining init-level skip is the NUCLEAR volume-key escape: a
 * physical "boot with no Sovereign daemon at all" hatch for the pathological
 * case where even the rescue-only daemon will not boot. That input-reading
 * hatch is a separate increment (not yet wired here); when added it is the sole
 * path that returns 0. Until then, always arm. Best-effort; never blocks. */
static int rescue_allows_daemon(void)
{
    /* NUCLEAR vol-key escape slots in here (separate increment): if a volume
     * key is held at boot, return 0 to skip the daemon entirely. */
    return 1; /* daemon owns tiering -> always arm (rescue-only daemon runs too) */
}

/* Build our augmented *.rc in /dev: original bytes + RC_INJECT, carrying the
 * original's SELinux label so the real init reads it as it would the stock
 * file. Returns 0 on success. Fully best-effort. */
static int build_inject_rc(void)
{
    /* Resolve the target once: try each candidate, first that opens wins and is
     * remembered in g_rc_tgt for the monitor's bind. If one already resolved,
     * reopen it. */
    int in = -1;
    if (g_rc_tgt[0]) {
        in = open(g_rc_tgt, O_RDONLY | O_CLOEXEC);
    } else {
        for (const char *const *c = RC_TGT_CANDIDATES; *c; c++) {
            in = open(*c, O_RDONLY | O_CLOEXEC);
            if (in >= 0) {
                strncpy(g_rc_tgt, *c, sizeof(g_rc_tgt) - 1);
                g_rc_tgt[sizeof(g_rc_tgt) - 1] = '\0';
                marker(MARK_RC_TARGET, g_rc_tgt); /* which rc we chose (diag) */
                break;
            }
        }
    }
    if (in < 0)
        return -1; /* no candidate mounted yet, or none exists */

    int out = open(RC_SRC_TMP, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (out < 0) { close(in); return -1; }

    char buf[8192];
    ssize_t r;
    while ((r = read(in, buf, sizeof(buf))) > 0) {
        ssize_t off = 0;
        while (off < r) {
            ssize_t w = write(out, buf + off, (size_t)(r - off));
            if (w <= 0) { close(in); close(out); return -1; }
            off += w;
        }
    }
    close(in);
    if (r < 0) { close(out); return -1; }

    const char *add = RC_INJECT;
    size_t alen = strlen(add), aoff = 0;
    while (aoff < alen) {
        ssize_t w = write(out, add + aoff, alen - aoff);
        if (w <= 0) { close(out); return -1; }
        aoff += (size_t)w;
    }
    close(out);

    /* Copy the original's SELinux label onto our copy so init's read sees the
     * same context (matters once enforcing; harmless on permissive). */
    char lbl[256];
    ssize_t ln = getxattr(g_rc_tgt, "security.selinux", lbl, sizeof(lbl));
    if (ln > 0)
        (void)setxattr(RC_SRC_TMP, "security.selinux", lbl, (size_t)ln, 0);

    return rename(RC_SRC_TMP, RC_SRC);
}

/* The monitor child: survives our exec into the real init. It (1) keeps the
 * patched policy present in /dev across the switch-root, (2) once the real
 * init has mounted /odm, bind-mounts our policy over the precompiled one —
 * racing to win before selinux_setup reads it (~1.3s in), and (3) gated by the
 * rescue guard, bind-mounts an augmented *.rc over a stock one before the real
 * init parses it in second stage, so sovereignd starts as a service. Fully
 * best-effort; it never blocks or affects the handoff. */
static void spawn_monitor(void)
{
    pid_t pid = fork();
    if (pid != 0)
        return; /* parent: carry on to handoff immediately */

    int bound = 0;
    int injected = 0;   /* rc bind done (or decided-skip) */
    int daemon_staged = 0; /* sovereignd dropped+labeled in live /dev */
    int token_staged = 0;  /* per-boot auth token dropped in the share mount */
    int dropped_after = 0;
    marker("/dev/sov_mon_start", "entered\n"); /* proof the child reached the loop */
    /* ~12s of fast coverage: the window from /odm mount to policy load is
     * roughly 0.8s..1.4s, but give generous margin against a slow boot. The
     * rc parse (second stage) is later still, so this window covers it too. */
    for (int i = 0; i < 6000; i++) {
        /* keep the source present (switch-root mounts a fresh /dev tmpfs) */
        (void)write_policy_once();
        if ((i & 0xFF) == 0)
            marker_num("/dev/sov_mon_beat", i); /* heartbeat */

        if (!bound) {
            /* target resolves once the real init has mounted /odm */
            errno = 0;
            if (mount(POLICY_SRC, POLICY_TGT, NULL, MS_BIND, NULL) == 0) {
                bound = 1;
                marker(MARK_BOUND, "bound\n");
                kmsg("<6>[sovereign] init-mon: policy bound over precompiled_sepolicy\n");
            } else {
                marker_num(MARK_ERR, errno); /* latest failure reason */
            }
        }

        /* rc injection (daemon launch), gated by the rescue guard. Attempt once
         * the target rc is reachable (its partition is mounted). The policy
         * bind above is always armed; only this daemon step is gated. */
        if (!injected) {
            if (!rescue_allows_daemon()) {
                /* Only reachable once the nuclear vol-key escape is wired;
                 * the daemon otherwise owns tiering and is always armed. */
                injected = 1; /* decided: no daemon this boot */
                marker(MARK_RC_SKIPPED, "nuclear-escape\n");
                kmsg("<4>[sovereign] init-mon: nuclear escape, daemon NOT armed\n");
            } else if (build_inject_rc() == 0) {
                errno = 0;
                if (mount(RC_SRC, g_rc_tgt, NULL, MS_BIND, NULL) == 0) {
                    injected = 1;
                    marker(MARK_RC_INJECTED, "injected\n");
                    kmsg("<6>[sovereign] init-mon: rc injected over stock rc\n");
                } else {
                    marker_num(MARK_RC_ERR, errno); /* bind failed; retry */
                }
            }
            /* build_inject_rc() failing just means the rc isn't mounted yet;
             * retry next iteration. */
        }

        /* Stage the daemon binary into the real init's /dev, labeled
         * sovereignd_exec, so the injected service can exec it in-domain. Inert
         * if the rc service never starts it (e.g. rescue gate closed), so this
         * is ungated and dropped once /proc/1/root/dev becomes writable. */
        if (!daemon_staged) {
            errno = 0;
            if (write_daemon_once() == 0) {
                daemon_staged = 1;
                marker(MARK_DAEMON, "staged\n");
                kmsg("<6>[sovereign] init-mon: sovereignd staged in /dev (sovereignd_exec)\n");
            } else {
                marker_num(MARK_DAEMON_ERR, errno); /* dev not up / write denied */
            }
        }

        /* Drop the per-boot token into the share mount. RETRIED every iteration
         * until it lands: urandom or the share dir may not be ready the first
         * time, and a daemon with no token loops "token file missing". */
        if (daemon_staged && !token_staged) {
            if (write_token_once() == 0) {
                token_staged = 1;
                marker("/dev/sov_token_staged", "staged\n");
            }
        }

        if (bound && injected && daemon_staged && token_staged) {
            /* re-assert the policy source a few times post-bind, then slow */
            if (++dropped_after > 50)
                break;
        }
        usleep(2000); /* 2ms */
    }
    /* Hold a little longer re-dropping the source in case of a late reader. */
    for (int i = 0; i < 400; i++) { (void)write_policy_once(); usleep(10000); }
    _exit(0);
}

int main(int argc, char **argv)
{
    (void)argc;

    kmsg("<6>[sovereign] init: PID 1 up, handing off to real init\n");

    /* Mount /proc in our (initramfs) root so the monitor child can reach PID 1's
     * live root via /proc/1/root after the real init switch_roots. Best-effort;
     * the dir may or may not already exist in the ramdisk. */
    (void)mkdir("/proc", 0755);
    (void)mount("proc", "/proc", "proc", 0, NULL);

    /* Arm the precompiled-sepolicy bind (fail-safe, detached child). */
    spawn_monitor();
    kmsg("<6>[sovereign] init: policy monitor armed\n");

    /* Hand off to the real init (renamed /init.real at repack). */
    execv("/init.real", argv);

    /* Fail-safe fallbacks — never return to the kernel. */
    kmsg("<3>[sovereign] /init.real exec failed, trying /system/bin/init\n");
    execv("/system/bin/init", argv);

    kmsg("<3>[sovereign] FATAL: no real init found to hand off to\n");
    return 1;
}

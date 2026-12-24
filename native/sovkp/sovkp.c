/*
 * sovkp - Sovereign's client for the KernelPatch 0.14.0 su manager.
 *
 * Why this exists: the kpatch CLI bundled from the APatch APK passes the uid as
 * the first argument of SUPERCALL_SU_GRANT_UID, but the 0.14.0 kernel reads that
 * argument as a pointer to a struct su_profile (kernel/patch/common/supercall.c
 * call_grant_uid), so every grant fails with -EFAULT. This tool makes the calls
 * exactly as kernel/patch/include/uapi/scdefs.h (tag 0.14.0) defines them.
 *
 * The SuperKey is read from the first line of stdin (never argv, so it is not
 * visible in /proc/<pid>/cmdline), except `-k KEY` for KernelPatch's own init
 * hook, which already passes the key on argv.
 *
 * usage: sovkp [-k KEY] hello | list | path | reset PATH | grant UID [TO_UID [SCTX]] | revoke UID
 */
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>

#define NR_SUPERCALL 45
#define KP_VERSION ((0 << 16) + (14 << 8) + 0)
#define SC_HELLO 0x1000
#define SC_HELLO_MAGIC 0x11581158
#define SC_SU_GRANT_UID 0x1100
#define SC_SU_REVOKE_UID 0x1101
#define SC_SU_LIST 0x1103
#define SC_SU_GET_PATH 0x1110
#define SC_SU_RESET_PATH 0x1111
#define SCONTEXT_LEN 0x60

struct su_profile {
    uid_t uid;
    uid_t to_uid;
    char scontext[SCONTEXT_LEN];
};

static long cmd(long c) { return ((long)KP_VERSION << 32) | (0x1158 << 16) | (c & 0xFFFF); }

static long sc(const char *key, long c, long a1, long a2) {
    long r = syscall(NR_SUPERCALL, key, cmd(c), a1, a2);
    return r < 0 ? -errno : r;
}

static int usage(void) {
    fprintf(stderr, "usage: sovkp [-k KEY] hello|list|path|reset PATH|grant UID [TO_UID [SCTX]]|revoke UID\n");
    return 2;
}

int main(int argc, char **argv) {
    char key[128] = {0};
    int i = 1;
    if (argc > 2 && !strcmp(argv[1], "-k")) {
        strncpy(key, argv[2], sizeof(key) - 1);
        i = 3;
    } else if (!fgets(key, sizeof(key), stdin)) {
        return usage();
    }
    key[strcspn(key, "\r\n")] = 0;
    if (!key[0] || i >= argc) return usage();
    const char *op = argv[i];

    if (!strcmp(op, "hello")) {
        long r = sc(key, SC_HELLO, 0, 0);
        if (r != SC_HELLO_MAGIC) return 1;
        puts("hello1158");
        return 0;
    }
    if (!strcmp(op, "list")) {
        uid_t uids[512];
        long n = sc(key, SC_SU_LIST, (long)uids, 512);
        if (n < 0) { fprintf(stderr, "list: %ld\n", n); return 1; }
        for (long k = 0; k < n; k++) printf("%u\n", uids[k]);
        return 0;
    }
    if (!strcmp(op, "path")) {
        char buf[128] = {0};
        long r = sc(key, SC_SU_GET_PATH, (long)buf, sizeof(buf));
        if (r < 0) { fprintf(stderr, "path: %ld\n", r); return 1; }
        puts(buf);
        return 0;
    }
    if (!strcmp(op, "reset") && i + 1 < argc) {
        long r = sc(key, SC_SU_RESET_PATH, (long)argv[i + 1], 0);
        if (r < 0) { fprintf(stderr, "reset: %ld\n", r); return 1; }
        return 0;
    }
    if (!strcmp(op, "grant") && i + 1 < argc) {
        struct su_profile p;
        memset(&p, 0, sizeof(p));
        p.uid = (uid_t)strtoul(argv[i + 1], NULL, 10);
        p.to_uid = i + 2 < argc ? (uid_t)strtoul(argv[i + 2], NULL, 10) : 0;
        if (i + 3 < argc) strncpy(p.scontext, argv[i + 3], SCONTEXT_LEN - 1);
        long r = sc(key, SC_SU_GRANT_UID, (long)&p, 0);
        if (r < 0) { fprintf(stderr, "grant: %ld\n", r); return 1; }
        return 0;
    }
    if (!strcmp(op, "revoke") && i + 1 < argc) {
        long r = sc(key, SC_SU_REVOKE_UID, (long)strtoul(argv[i + 1], NULL, 10), 0);
        if (r < 0) { fprintf(stderr, "revoke: %ld\n", r); return 1; }
        return 0;
    }
    return usage();
}

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

/* Only installed in the disposable emulator. Preserve Box64's argv and Wine environment. */
int main(int argc, char **argv) {
    if (argc < 1) return 1;
    char original[PATH_MAX];
    if (snprintf(original, sizeof original, "%s.original", argv[0]) >= (int)sizeof original) return 1;
    const char *log = getenv("NTH_UBISOFT_TRACE_PATH");
    if (log) {
        int fd = open(log, O_WRONLY | O_CREAT | O_APPEND, 0600);
        if (fd < 0 || dup2(fd, STDERR_FILENO) < 0 || dup2(fd, STDOUT_FILENO) < 0) {
            perror("opening test output");
            return 1;
        }
        if (fd > STDERR_FILENO) close(fd);
    }
    execv(original, argv);
    perror("starting Box64");
    return 1;
}

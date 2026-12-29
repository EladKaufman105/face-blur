// Transcribes 16 kHz mono PCM16 WAV files with tinyasr's whole-file pass; prints one JSON line per file.
// Usage: run <model.tzf> <silero.onnx> <lang> <threads> <wav>...
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec * 1e-9; }
int main(int c, char **v) {
    char err[512] = "";
    double t0 = now();
    tinyasr_models *m = tinyasr_load_file(v[1], v[2], err, sizeof err);
    if (!m) { fprintf(stderr, "load: %s\n", err); return 1; }
    tinyasr_set_threads(m, atoi(v[4]));
    fprintf(stderr, "load_sec %.2f\n", now() - t0);
    for (int i = 5; i < c; i++) {
        FILE *f = fopen(v[i], "rb");
        if (!f) return 2;
        fseek(f, 0, SEEK_END); long n = (ftell(f) - 44) / 2; fseek(f, 44, SEEK_SET);
        short *s = malloc(n * 2); float *x = malloc(n * 4);
        if (fread(s, 2, n, f) != (size_t) n) return 3;
        fclose(f);
        for (long k = 0; k < n; k++) x[k] = s[k] / 32768.0f;
        t0 = now();
        tinyasr_file *a = tinyasr_file_new(m, v[3], 0, err, sizeof err);
        if (!a) { fprintf(stderr, "file: %s\n", err); return 4; }
        printf("{\"audio\":%.2f,\"parts\":[", n / 16000.0);
        int first = 1; const char *j;
        for (long k = 0; k <= n; k += 16000) {
            if (k < n) tinyasr_file_push(a, x + k, n - k < 16000 ? n - k : 16000);
            if (k + 16000 > n) tinyasr_file_finish(a);
            while ((j = tinyasr_file_next(a))) { printf("%s%s", first ? "" : ",", j); first = 0; }
        }
        printf("],\"sec\":%.3f}\n", now() - t0);
        fflush(stdout);
        tinyasr_file_free(a); free(s); free(x);
    }
    tinyasr_free(m);
}

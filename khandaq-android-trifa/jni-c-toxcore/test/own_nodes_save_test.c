/*
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): khandaq_save_without_nodes (own_nodes_save.h), which create_tox
 * runs on the decrypted save under Only my nodes, against every case "saves" of tools/own-nodes/own_nodes_vectors.json,
 * read from the repository. Standard C alone; run_own_nodes_save_test.sh builds and runs it, design/check.sh runs that.
 *
 *   own_nodes_save_test <path of own_nodes_vectors.json>
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../own_nodes_save.h"

static char *read_file(const char *path, size_t *size)
{
    FILE *f = fopen(path, "rb");
    char *data;
    long n;

    if (f == NULL)
    {
        return NULL;
    }

    if (fseek(f, 0, SEEK_END) != 0 || (n = ftell(f)) < 0 || fseek(f, 0, SEEK_SET) != 0)
    {
        fclose(f);
        return NULL;
    }

    data = malloc((size_t)n + 1);

    if (data == NULL || fread(data, 1, (size_t)n, f) != (size_t)n)
    {
        free(data);
        fclose(f);
        return NULL;
    }

    fclose(f);
    data[n] = '\0';
    *size = (size_t)n;
    return data;
}

/* The string value of "name" at or after *at and before end, its escapes left as they are; *at moves past it. */
static char *string_after(const char *name, const char **at, const char *end)
{
    char pattern[64];
    const char *start;
    const char *p;
    char *out;

    snprintf(pattern, sizeof(pattern), "\"%s\": \"", name);
    start = strstr(*at, pattern);

    if (start == NULL || start >= end)
    {
        return NULL;
    }

    start += strlen(pattern);

    for (p = start; *p != '\0' && *p != '"'; p++)
    {
        if (*p == '\\' && p[1] != '\0')
        {
            p++;
        }
    }

    out = malloc((size_t)(p - start) + 1);

    if (out == NULL)
    {
        return NULL;
    }

    memcpy(out, start, (size_t)(p - start));
    out[p - start] = '\0';
    *at = p;
    return out;
}

static int hex_value(char c)
{
    if (c >= '0' && c <= '9')
    {
        return c - '0';
    }

    if (c >= 'a' && c <= 'f')
    {
        return c - 'a' + 10;
    }

    if (c >= 'A' && c <= 'F')
    {
        return c - 'A' + 10;
    }

    return -1;
}

static uint8_t *bytes_of_hex(const char *hex, size_t *length)
{
    const size_t n = strlen(hex);
    uint8_t *out;
    size_t i;

    if (n % 2 != 0)
    {
        return NULL;
    }

    out = malloc(n / 2 + 1);

    if (out == NULL)
    {
        return NULL;
    }

    for (i = 0; i < n / 2; i++)
    {
        const int hi = hex_value(hex[2 * i]);
        const int lo = hex_value(hex[2 * i + 1]);

        if (hi < 0 || lo < 0)
        {
            free(out);
            return NULL;
        }

        out[i] = (uint8_t)(hi * 16 + lo);
    }

    *length = n / 2;
    return out;
}

int main(int argc, char **argv)
{
    size_t size = 0;
    char *json;
    const char *at;
    const char *end;
    int cases = 0;
    int failed = 0;

    if (argc != 2)
    {
        fprintf(stderr, "usage: %s <own_nodes_vectors.json>\n", argv[0]);
        return 2;
    }

    json = read_file(argv[1], &size);

    if (json == NULL)
    {
        fprintf(stderr, "own nodes save: cannot read %s\n", argv[1]);
        return 2;
    }

    at = strstr(json, "\"saves\": [");
    end = at == NULL ? NULL : strstr(at, "\"migrations\": [");

    if (at == NULL || end == NULL)
    {
        fprintf(stderr, "own nodes save: no cases \"saves\" before \"migrations\" in %s\n", argv[1]);
        free(json);
        return 2;
    }

    for (;;)
    {
        char *says = string_after("says", &at, end);
        char *save_hex;
        char *bytes_hex;
        const char *parsed_at;
        uint8_t *save;
        uint8_t *bytes;
        size_t save_length = 0;
        size_t bytes_length = 0;
        size_t kept;
        int expect_read;
        int read = -1;

        if (says == NULL)
        {
            break;
        }

        save_hex = string_after("save", &at, end);
        bytes_hex = string_after("bytes", &at, end);
        parsed_at = strstr(at, "\"parsed\": ");

        if (save_hex == NULL || bytes_hex == NULL || parsed_at == NULL || parsed_at >= end)
        {
            fprintf(stderr, "own nodes save: case \"%s\" is not whole\n", says);
            return 2;
        }

        expect_read = strncmp(parsed_at + strlen("\"parsed\": "), "true", 4) == 0;
        save = bytes_of_hex(save_hex, &save_length);
        bytes = bytes_of_hex(bytes_hex, &bytes_length);

        if (save == NULL || bytes == NULL)
        {
            fprintf(stderr, "own nodes save: case \"%s\" holds no hex\n", says);
            return 2;
        }

        kept = khandaq_save_without_nodes(save, save_length, &read);

        if (kept != bytes_length || memcmp(save, bytes, bytes_length) != 0 || read != expect_read)
        {
            fprintf(stderr, "FAIL: %s: %zu bytes, read %d; the vectors give %zu bytes, read %d\n", says, kept, read,
                    bytes_length, expect_read);
            failed++;
        }

        cases++;
        free(says);
        free(save_hex);
        free(bytes_hex);
        free(save);
        free(bytes);
    }

    free(json);

    if (cases < 10)
    {
        fprintf(stderr, "own nodes save: %d cases read, the vectors hold 10 or more\n", cases);
        return 1;
    }

    if (failed != 0)
    {
        fprintf(stderr, "own nodes save: %d of %d cases fail\n", failed, cases);
        return 1;
    }

    printf("own nodes save: %d cases as the vectors give\n", cases);
    return 0;
}

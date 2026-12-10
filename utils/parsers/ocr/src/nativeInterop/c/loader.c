#include <stddef.h>
#include "ocr_embed.h"

#if defined(_WIN32)
#include <windows.h>
#define OCR_SECTION ".section .rdata,\"dr\""
#define OCR_SYMBOL(s) s
#elif defined(__APPLE__)
#include <dlfcn.h>
#define OCR_SECTION ".const_data"
#define OCR_SYMBOL(s) "_" s
#else
#include <dlfcn.h>
#define OCR_SECTION ".section .rodata"
#define OCR_SYMBOL(s) s
#endif

#define OCR_EMBED(symbol, name, path) \
    __asm__(OCR_SECTION "\n.globl " OCR_SYMBOL(#symbol) "\n.globl " OCR_SYMBOL(#symbol "_end") \
        "\n.balign 16\n" OCR_SYMBOL(#symbol) ":\n.incbin \"" path "\"\n" OCR_SYMBOL(#symbol "_end") ":\n.text\n"); \
    extern const unsigned char symbol[], symbol##_end[];
OCR_FILES(OCR_EMBED)

#define OCR_ENTRY(symbol, name, path) {name, symbol, symbol##_end},
static const struct {
    const char *name;
    const unsigned char *bytes;
    const unsigned char *end;
} files[] = {OCR_FILES(OCR_ENTRY)};

int mm_ocr_file_count(void) { return sizeof(files) / sizeof(files[0]); }
const char *mm_ocr_file_name(int index) { return files[index].name; }
const unsigned char *mm_ocr_file(int index, size_t *size) {
    *size = files[index].end - files[index].bytes;
    return files[index].bytes;
}

#define TESS_FUNCTIONS(X) \
    X(void *, TessBaseAPICreate, (void)) \
    X(void, TessBaseAPIDelete, (void *)) \
    X(int, TessBaseAPIInit5, (void *, const unsigned char *, int, const char *, int, char **, int, char **, char **, size_t, int)) \
    X(void, TessBaseAPISetPageSegMode, (void *, int)) \
    X(void, TessBaseAPISetImage, (void *, const unsigned char *, int, int, int, int)) \
    X(void, TessBaseAPISetSourceResolution, (void *, int)) \
    X(int, TessBaseAPIRecognize, (void *, void *)) \
    X(void *, TessBaseAPIGetIterator, (void *)) \
    X(void *, TessResultIteratorGetPageIterator, (void *)) \
    X(int, TessPageIteratorBoundingBox, (void *, int, int *, int *, int *, int *)) \
    X(char *, TessResultIteratorGetUTF8Text, (void *, int)) \
    X(int, TessResultIteratorNext, (void *, int)) \
    X(void, TessResultIteratorDelete, (void *)) \
    X(void, TessDeleteText, (const char *))

#define DECLARE(result, name, args) static result (*name) args;
TESS_FUNCTIONS(DECLARE)

#if defined(_WIN32)
static HMODULE load_dll(const char *path, const char **error) {
    wchar_t wide[32768];
    static char message[64];
    if (!MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, wide, sizeof(wide) / sizeof(wide[0]))) {
        *error = "Invalid OCR library path";
        return NULL;
    }
    HMODULE library = LoadLibraryW(wide);
    if (!library) {
        wsprintfA(message, "LoadLibrary failed (error %lu)", GetLastError());
        *error = message;
    }
    return library;
}
#endif

const char *mm_ocr_preload(const char *path) {
#if defined(_WIN32)
    const char *error = NULL;
    load_dll(path, &error);
    return error;
#else
    return NULL;
#endif
}

// Windows resolves the preloaded MinGW DLLs by name. Other platforms use the engine's relative loader paths.
const char *mm_ocr_load(const char *path) {
#if defined(_WIN32)
    const char *error = NULL;
    HMODULE library = load_dll(path, &error);
    if (!library) return error;
#define LOOKUP(name) GetProcAddress(library, #name)
#else
    void *library = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!library) return dlerror();
#define LOOKUP(name) dlsym(library, #name)
#endif
#define BIND(result, name, args) name = (__typeof__(name))LOOKUP(name); if (!name) return "Missing OCR function " #name;
    TESS_FUNCTIONS(BIND)
    return NULL;
}

typedef void (*mm_ocr_word)(void *, const char *, int, int, int, int);

int mm_ocr_recognize(const unsigned char *image, int width, int height, int resolution, int layout, mm_ocr_word word, void *context) {
    const int word_level = 3;
    const int lstm_only = 1;
    void *handle = TessBaseAPICreate();
    if (!handle) return 0;
    const int model = mm_ocr_file_count() - 1;
    const int init = TessBaseAPIInit5(handle, files[model].bytes, files[model].end - files[model].bytes,
                                      "eng", lstm_only, NULL, 0, NULL, NULL, 0, 0);
    if (init != 0) {
        TessBaseAPIDelete(handle);
        return 0;
    }
    TessBaseAPISetPageSegMode(handle, layout);
    TessBaseAPISetImage(handle, image, width, height, 1, width);
    TessBaseAPISetSourceResolution(handle, resolution);
    int ok = TessBaseAPIRecognize(handle, NULL) == 0;
    void *result = ok ? TessBaseAPIGetIterator(handle) : NULL;
    if (result) {
        void *page = TessResultIteratorGetPageIterator(result);
        do {
            int left, top, right, bottom;
            if (TessPageIteratorBoundingBox(page, word_level, &left, &top, &right, &bottom)) {
                char *text = TessResultIteratorGetUTF8Text(result, word_level);
                if (text) {
                    word(context, text, left, top, right, bottom);
                    TessDeleteText(text);
                }
            }
        } while (TessResultIteratorNext(result, word_level));
        TessResultIteratorDelete(result);
    }
    TessBaseAPIDelete(handle);
    return ok;
}

/* Hand-written config.h for building LibreDWG 0.13.3 on Android (bionic),
 * minSdk 26, arm64-v8a / armeabi-v7a / x86 / x86_64.
 * Replaces the autoconf-generated src/config.h.
 *
 * Build profile: DWG decoder + ASCII DXF writer only.
 *   - USE_WRITE is NOT defined   -> no DWG encoder, no DXF/JSON importers
 *   - DISABLE_JSON is defined    -> no JSON/GeoJSON
 *   - DISABLE_DXF is NOT defined -> out_dxf.c is compiled
 *   - USE_TRACING is NOT defined -> LIBREDWG_TRACE env var is ignored
 */
#ifndef LIBREDWG_ANDROID_CONFIG_H
#define LIBREDWG_ANDROID_CONFIG_H

#define PACKAGE_NAME "LibreDWG"
#define PACKAGE_TARNAME "libredwg"
#define PACKAGE_VERSION "0.13.3"
#define PACKAGE_STRING "LibreDWG 0.13.3"
#define PACKAGE_BUGREPORT "libredwg@gnu.org"
#define PACKAGE_URL "https://savannah.gnu.org/projects/libredwg/"

/* Release build: bit_nan() yields 0.0 instead of a real NaN, less debug. */
#define IS_RELEASE 1
#define DISABLE_JSON 1
#define DISABLE_BINDINGS 1

/* Never dereference unaligned 16/32/64-bit pointers into the file buffer
 * (matters on armeabi-v7a, harmless elsewhere). */
#define HAVE_ALIGNED_ACCESS_REQUIRED 1

#define SIZEOF_SIZE_T __SIZEOF_SIZE_T__
#define SIZEOF_WCHAR_T __SIZEOF_WCHAR_T__ /* 4 on Android: no native UCS-2 */

#define AX_STRCASECMP_HEADER <strings.h>
#define STDC_HEADERS 1
#define HAVE_C99 1
#define HAVE__BOOL 1

/* headers */
#define HAVE_ALLOCA 1
#define HAVE_ALLOCA_H 1
#define HAVE_BYTESWAP_H 1
#define HAVE_CTYPE_H 1
#define HAVE_DLFCN_H 1
#define HAVE_ENDIAN_H 1
#define HAVE_FLOAT_H 1
#define HAVE_GETOPT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIBGEN_H 1
#define HAVE_LIMITS_H 1
#define HAVE_MALLOC_H 1
#define HAVE_STDDEF_H 1
#define HAVE_STDINT_H 1
#define HAVE_STDIO_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRINGS_H 1
#define HAVE_STRING_H 1
#define HAVE_SYS_PARAM_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_SYS_TIME_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_UNISTD_H 1
#define HAVE_WCHAR_H 1
#define HAVE_WCTYPE_H 1
/* iconv exists in bionic only since API 28; LibreDWG's built-in codepage
 * tables (src/codepages/) are used instead. */
/* #undef HAVE_ICONV */
/* #undef HAVE_ICONV_H */

/* functions */
#define HAVE_BASENAME 1
#define HAVE_BE64TOH 1
#define HAVE_HTOBE16 1
#define HAVE_HTOBE32 1
#define HAVE_HTOBE64 1
#define HAVE_HTOLE32 1
#define HAVE_HTOLE64 1
#define HAVE_LE16TOH 1
#define HAVE_LE32TOH 1
#define HAVE_LE64TOH 1
#define HAVE_FLOOR 1
#define HAVE_SQRT 1
#define HAVE_LIBM 1
#define HAVE_GETTIMEOFDAY 1
#define HAVE_GMTIME_R 1
#define HAVE_MALLOC 1
#define HAVE_REALLOC 1
#define HAVE_MEMCHR 1
#define HAVE_MEMMEM 1
#define HAVE_MEMMOVE 1
#define HAVE_SETENV 1
#define HAVE_STRCASECMP 1
#define HAVE_STRCASESTR 1
#define HAVE_STRCHR 1
#define HAVE_STRNLEN 1
#define HAVE_STRRCHR 1
#define HAVE_STRSTR 1
#define HAVE_STRTOL 1
#define HAVE_STRTOLL 1
#define HAVE_STRTOUL 1
#define HAVE_STRTOULL 1
#define HAVE_WCSCMP 1
#define HAVE_WCSCPY 1
#define HAVE_WCSLEN 1
#define HAVE_WCSNLEN 1
#define HAVE_WCSSTR 1

/* compiler attributes (clang) */
#define HAVE_ATTRIBUTE_VISIBILITY_DEFAULT 1
#define HAVE_FUNC_ATTRIBUTE_ALIGNED 1
#define HAVE_FUNC_ATTRIBUTE_FORMAT 1
#define HAVE_FUNC_ATTRIBUTE_GNU_FORMAT 1
#define HAVE_FUNC_ATTRIBUTE_MALLOC 1
#define HAVE_FUNC_ATTRIBUTE_NORETURN 1
#define HAVE_FUNC_ATTRIBUTE_RETURNS_NONNULL 1

#endif /* LIBREDWG_ANDROID_CONFIG_H */

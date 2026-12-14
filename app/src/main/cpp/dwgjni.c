/*
 * dwgjni.c - DWG -> ASCII DXF conversion for Android via LibreDWG.
 *
 * Mirrors the read/write setup of LibreDWG's programs/dwg2dxf.c:
 *   dwg_read_file() -> Bit_Chain{version, from_version, fh} -> dwg_write_dxf()
 * The DXF is written in the same version as the source DWG (no --as).
 *
 * This file links against LibreDWG, which is GPLv3-or-later.
 *
 * Define DWGJNI_NO_JNI to compile only dwgjni_convert() (used by the
 * command-line test harness, no jni.h needed).
 */
#include <errno.h>
#include <pthread.h>
#include <setjmp.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include <dwg.h>
#include "bits.h"    /* Bit_Chain */
#include "out_dxf.h" /* dwg_write_dxf */

#ifdef __ANDROID__
#  include <android/log.h>
#  define LOGW(...) __android_log_print (ANDROID_LOG_WARN, "dwgjni", __VA_ARGS__)
#else
#  define LOGW(...) fprintf (stderr, __VA_ARGS__)
#endif

int dwgjni_convert (const char *in_path, const char *out_path);

/* LibreDWG keeps per-file static state (loglevel, current version, ...), so
 * conversions are serialized. */
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

/* ---- crash guard ---------------------------------------------------------
 * LibreDWG is not hardened against every malformed file. While a conversion
 * runs, SIGSEGV/SIGBUS/SIGFPE/SIGABRT raised *on the converting thread* are
 * turned into an error return via siglongjmp instead of killing the app.
 * Signals from any other thread are forwarded to the previously installed
 * handler (ART's), and the previous handlers are restored afterwards.
 * After a caught crash the Dwg_Data is deliberately leaked: its heap state
 * is unknown and freeing it could crash again.
 */
static const int g_sigs[] = { SIGSEGV, SIGBUS, SIGFPE, SIGABRT };
#define NSIGS ((int)(sizeof (g_sigs) / sizeof (g_sigs[0])))
static struct sigaction g_old[NSIGS];
static sigjmp_buf g_jmp;
static volatile pid_t g_guard_tid; /* 0 = guard inactive */

static void
guard_handler (int sig, siginfo_t *info, void *ctx)
{
  if (g_guard_tid != 0 && gettid () == g_guard_tid)
    siglongjmp (g_jmp, sig);

  /* Not ours: chain to the previous handler. */
  for (int i = 0; i < NSIGS; i++)
    {
      if (g_sigs[i] != sig)
        continue;
      if (g_old[i].sa_flags & SA_SIGINFO)
        {
          if (g_old[i].sa_sigaction)
            {
              g_old[i].sa_sigaction (sig, info, ctx);
              return;
            }
        }
      else if (g_old[i].sa_handler == SIG_IGN)
        return;
      else if (g_old[i].sa_handler != SIG_DFL)
        {
          g_old[i].sa_handler (sig);
          return;
        }
      break;
    }
  signal (sig, SIG_DFL);
  raise (sig);
}

static void
guard_install (void)
{
  struct sigaction sa;
  memset (&sa, 0, sizeof (sa));
  sa.sa_sigaction = guard_handler;
  sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
  sigemptyset (&sa.sa_mask);
  for (int i = 0; i < NSIGS; i++)
    sigaction (g_sigs[i], &sa, &g_old[i]);
}

static void
guard_remove (void)
{
  g_guard_tid = 0;
  for (int i = 0; i < NSIGS; i++)
    sigaction (g_sigs[i], &g_old[i], NULL);
}

/* ---- conversion ----------------------------------------------------------
 * Returns 0 on success, otherwise the LibreDWG error bitmask (Dwg_Error).
 * Non-critical errors (< DWG_ERR_CRITICAL) count as success once the DXF has
 * been written. On failure no output file is left behind.
 */
int
dwgjni_convert (const char *in_path, const char *out_path)
{
  /* volatile/static: must survive siglongjmp */
  static Dwg_Data dwg;
  static Bit_Chain dat;
  volatile int error = 0;
  volatile int stage = 0; /* 0 read, 1 write, 2 free */
  int sig;

  if (!in_path || !out_path || !*in_path || !*out_path
      || strcmp (in_path, out_path) == 0)
    return DWG_ERR_IOERROR;

  pthread_mutex_lock (&g_lock);
  memset (&dwg, 0, sizeof (dwg));
  memset (&dat, 0, sizeof (dat));
  dwg.opts = 0; /* loglevel 0: nothing on stderr */

  guard_install ();
  sig = sigsetjmp (g_jmp, 1);
  if (sig == 0)
    {
      g_guard_tid = gettid ();

      error = dwg_read_file (in_path, &dwg);
#ifdef DWGJNI_TEST_CRASH /* test harness only: exercise the crash guard */
      if (getenv ("DWGJNI_TEST_CRASH"))
        *(volatile int *)(size_t)atoi (getenv ("DWGJNI_TEST_CRASH")) = 1;
#endif
      if (error < DWG_ERR_CRITICAL)
        {
          stage = 1;
          dat.version = dwg.header.version;
          dat.from_version = dwg.header.from_version;
          dat.fh = fopen (out_path, "wb");
          if (!dat.fh)
            error = DWG_ERR_IOERROR;
          else
            {
              int werr = dwg_write_dxf (&dat, &dwg);
              FILE *fh = dat.fh;
              dat.fh = NULL;
              if (ferror (fh))
                werr |= DWG_ERR_IOERROR;
              if (fclose (fh) != 0)
                werr |= DWG_ERR_IOERROR;
              error = werr;
            }
        }
      stage = 2;
      dwg_free (&dwg);
      guard_remove ();
    }
  else
    {
      guard_remove ();
      LOGW ("signal %d caught while %s DWG", sig,
            stage == 0 ? "reading" : stage == 1 ? "converting" : "freeing");
      if (dat.fh)
        {
          fclose (dat.fh);
          dat.fh = NULL;
        }
      /* A crash while freeing happens after the DXF was completely written
         and closed; keep that result. */
      if (stage != 2)
        error = error | DWG_ERR_INTERNALERROR;
    }

  if (error >= DWG_ERR_CRITICAL)
    {
      if (stage >= 1)
        unlink (out_path);
      pthread_mutex_unlock (&g_lock);
      return error;
    }
  pthread_mutex_unlock (&g_lock);
  return 0;
}

#ifndef DWGJNI_NO_JNI
#  include <jni.h>

/* Kotlin:
 *   package dev.cadviewer.app.dwg
 *   object DwgNative {
 *       init { System.loadLibrary("dwgjni") }
 *       @JvmStatic external fun dwgToDxf(inPath: String, outPath: String): Int
 *   }
 */
JNIEXPORT jint JNICALL
Java_dev_cadviewer_app_dwg_DwgNative_dwgToDxf (JNIEnv *env, jclass clazz,
                                               jstring inPath, jstring outPath)
{
  const char *in, *out;
  jint ret;
  (void)clazz;

  if (!inPath || !outPath)
    return DWG_ERR_IOERROR;
  in = (*env)->GetStringUTFChars (env, inPath, NULL);
  if (!in)
    return DWG_ERR_OUTOFMEM;
  out = (*env)->GetStringUTFChars (env, outPath, NULL);
  if (!out)
    {
      (*env)->ReleaseStringUTFChars (env, inPath, in);
      return DWG_ERR_OUTOFMEM;
    }

  ret = (jint)dwgjni_convert (in, out);

  (*env)->ReleaseStringUTFChars (env, outPath, out);
  (*env)->ReleaseStringUTFChars (env, inPath, in);
  return ret;
}
#endif /* DWGJNI_NO_JNI */

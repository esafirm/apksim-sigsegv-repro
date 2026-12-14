#include <android/log.h>
#include <jni.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>

#define TAG "SigRepro"

static struct sigaction previous_action;
static int chain_to_previous;

static const char *describe(const struct sigaction *action) {
    if (action->sa_flags & SA_SIGINFO) return "a SA_SIGINFO handler";
    if (action->sa_handler == SIG_DFL) return "SIG_DFL";
    if (action->sa_handler == SIG_IGN) return "SIG_IGN";
    return "a plain handler";
}

// A crash reporter's handler. On a device, libsigchain keeps ART's handler in front, so ART turns
// implicit null checks into NullPointerExceptions before this ever runs.
//
// Default: treat the fault as fatal like Crashlytics NDK, reset to SIG_DFL and re-raise.
// chain_to_previous: call the handler that was installed before this one directly instead.
static void on_segv(int signal_number, siginfo_t *info, void *context) {
    __android_log_print(ANDROID_LOG_ERROR, TAG,
                        "native SIGSEGV handler reached: fault addr=%p. ART should have turned "
                        "this into a NullPointerException before any app handler saw it.",
                        info->si_addr);

    if (chain_to_previous && (previous_action.sa_flags & SA_SIGINFO)) {
        previous_action.sa_sigaction(signal_number, info, context);
        return;
    }
    signal(SIGSEGV, SIG_DFL);
    raise(signal_number);
}

JNIEXPORT jstring JNICALL
Java_com_example_sigrepro_MainActivity_installSegvHandler(JNIEnv *env, jclass clazz,
                                                         jboolean chain) {
    (void) clazz;
    chain_to_previous = chain;
    struct sigaction action;
    memset(&action, 0, sizeof(action));
    sigemptyset(&action.sa_mask);
    action.sa_sigaction = on_segv;
    action.sa_flags = SA_SIGINFO | SA_ONSTACK;

    char message[160];
    if (sigaction(SIGSEGV, &action, &previous_action) != 0) {
        snprintf(message, sizeof(message), "sigaction(SIGSEGV) failed");
    } else {
        snprintf(message, sizeof(message), "SIGSEGV handler installed, previous handler was %s",
                 describe(&previous_action));
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "%s", message);
    return (*env)->NewStringUTF(env, message);
}

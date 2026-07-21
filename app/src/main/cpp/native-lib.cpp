#include <jni.h>
#include <string>
#include <cstdlib>
#include <cstring>
#include <unistd.h>
#include <libgen.h>
#include <pthread.h>
#include <cstdio>
#include <android/log.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "NodeJNI", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "NodeJNI", __VA_ARGS__)

namespace node {
    int Start(int argc, char** argv);
}

static int pfd[2];
static pthread_t thr;
static FILE* g_logFile = nullptr;

static void *logger_thread(void *) {
    ssize_t rdsz;
    char buf[2048];
    while ((rdsz = read(pfd[0], buf, sizeof(buf) - 1)) > 0) {
        buf[rdsz] = 0;
        __android_log_write(ANDROID_LOG_INFO, "NodeJS", buf);
        if (g_logFile) {
            fputs(buf, g_logFile);
            fflush(g_logFile);
        }
    }
    return nullptr;
}

static void start_logger() {
    setvbuf(stdout, nullptr, _IOLBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);
    pipe(pfd);
    dup2(pfd[1], 1);
    dup2(pfd[1], 2);
    if (pthread_create(&thr, nullptr, logger_thread, nullptr) == 0) {
        pthread_detach(thr);
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_upipos_connectivity_NodeRunner_startNodeWithArguments(
        JNIEnv *env,
        jobject instance,
        jobjectArray arguments) {

    jsize argc = env->GetArrayLength(arguments);
    char **argv = (char **) malloc(sizeof(char *) * argc);

    for (int i = 0; i < argc; i++) {
        jstring arg = (jstring) env->GetObjectArrayElement(arguments, i);
        const char *str = env->GetStringUTFChars(arg, nullptr);
        argv[i] = strdup(str);
        env->ReleaseStringUTFChars(arg, str);
    }

    if (argc > 1 && argv[1] != nullptr) {
        char *scriptPath = strdup(argv[1]);
        char *dirPath = dirname(scriptPath);
        if (dirPath != nullptr) {
            LOGI("Setting Node CWD & HOME to writable dir: %s", dirPath);
            chdir(dirPath);
            setenv("HOME", dirPath, 1);
            setenv("TMPDIR", dirPath, 1);

            char logPath[1024];
            snprintf(logPath, sizeof(logPath), "%s/node_console.log", dirPath);
            g_logFile = fopen(logPath, "w");
            if (g_logFile) {
                fputs("[NodeJNI] Logger initialized in native-lib.cpp\n", g_logFile);
                fflush(g_logFile);
            }
        }
        free(scriptPath);
    }

    start_logger();

    LOGI("Starting Node engine via JNI with %d arguments", argc);
    int result = node::Start(argc, argv);
    LOGI("Node engine exited with code %d", result);

    if (g_logFile) {
        fprintf(g_logFile, "[NodeJNI] Node engine exited with code %d\n", result);
        fflush(g_logFile);
        fclose(g_logFile);
        g_logFile = nullptr;
    }

    for (int i = 0; i < argc; i++) {
        free(argv[i]);
    }
    free(argv);

    return result;
}

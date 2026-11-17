// Test-only JVMTI driver: post the same AWT event as the native close button.
// Used against the unmodified packaged app without Accessibility permissions.
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static JavaVM *vm;
static char *trigger;

static void *close_window(void *unused) {
    (void)unused;
    for (int attempt = 0; attempt < 1200; ++attempt) {
        if (access(trigger, F_OK) == 0) break;
        usleep(100000);
        if (attempt == 1199) return NULL;
    }
    JNIEnv *env = NULL;
    if ((*vm)->AttachCurrentThreadAsDaemon(vm, (void **)&env, NULL) != JNI_OK) return NULL;
    jclass frame_class = (*env)->FindClass(env, "java/awt/Frame");
    jclass event_class = (*env)->FindClass(env, "java/awt/event/WindowEvent");
    jclass toolkit_class = (*env)->FindClass(env, "java/awt/Toolkit");
    jclass queue_class = (*env)->FindClass(env, "java/awt/EventQueue");
    if ((*env)->ExceptionCheck(env)) goto done;
    jmethodID frames_id = (*env)->GetStaticMethodID(env, frame_class, "getFrames", "()[Ljava/awt/Frame;");
    jmethodID title_id = (*env)->GetMethodID(env, frame_class, "getTitle", "()Ljava/lang/String;");
    jmethodID event_id = (*env)->GetMethodID(env, event_class, "<init>", "(Ljava/awt/Window;I)V");
    jfieldID closing_id = (*env)->GetStaticFieldID(env, event_class, "WINDOW_CLOSING", "I");
    jmethodID toolkit_id = (*env)->GetStaticMethodID(env, toolkit_class, "getDefaultToolkit", "()Ljava/awt/Toolkit;");
    jmethodID queue_id = (*env)->GetMethodID(env, toolkit_class, "getSystemEventQueue", "()Ljava/awt/EventQueue;");
    jmethodID post_id = (*env)->GetMethodID(env, queue_class, "postEvent", "(Ljava/awt/AWTEvent;)V");
    if ((*env)->ExceptionCheck(env)) goto done;
    jobjectArray frames = (*env)->CallStaticObjectMethod(env, frame_class, frames_id);
    for (jsize i = 0; i < (*env)->GetArrayLength(env, frames); ++i) {
        jobject frame = (*env)->GetObjectArrayElement(env, frames, i);
        jstring title = (*env)->CallObjectMethod(env, frame, title_id);
        const char *text = (*env)->GetStringUTFChars(env, title, NULL);
        int matches = strcmp(text, "LogNeko") == 0;
        (*env)->ReleaseStringUTFChars(env, title, text);
        if (matches) {
            jobject toolkit = (*env)->CallStaticObjectMethod(env, toolkit_class, toolkit_id);
            jobject queue = (*env)->CallObjectMethod(env, toolkit, queue_id);
            jint closing = (*env)->GetStaticIntField(env, event_class, closing_id);
            jobject event = (*env)->NewObject(env, event_class, event_id, frame, closing);
            (*env)->CallVoidMethod(env, queue, post_id, event);
            break;
        }
    }
done:
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionDescribe(env);
    (*vm)->DetachCurrentThread(vm);
    return NULL;
}

JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM *java_vm, char *options, void *reserved) {
    (void)reserved;
    if (options == NULL) return JNI_ERR;
    vm = java_vm;
    trigger = strdup(options);
    pthread_t worker;
    if (pthread_create(&worker, NULL, close_window, NULL) != 0) return JNI_ERR;
    pthread_detach(worker);
    return JNI_OK;
}

#include <jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <cstring>
#include <limits>
#include <vector>

namespace {
constexpr GLenum elapsed = 0x88BF; // GL_TIME_ELAPSED_EXT
constexpr GLenum disjoint = 0x8FBB; // GL_GPU_DISJOINT_EXT
using Gen = void (GL_APIENTRYP)(GLsizei, GLuint*);
using Delete = void (GL_APIENTRYP)(GLsizei, const GLuint*);
using Begin = void (GL_APIENTRYP)(GLenum, GLuint);
using End = void (GL_APIENTRYP)(GLenum);
using Get = void (GL_APIENTRYP)(GLuint, GLenum, GLuint*);
using Get64 = void (GL_APIENTRYP)(GLuint, GLenum, GLuint64*);
using Query = void (GL_APIENTRYP)(GLenum, GLenum, GLint*);
template<typename T> T proc(const char* name) {
    return reinterpret_cast<T>(eglGetProcAddress(name));
}
// One GL owner thread per view. Re-probed on each new context.
thread_local Gen gen = nullptr;
thread_local Delete del = nullptr;
thread_local Begin begin = nullptr;
thread_local End end = nullptr;
thread_local Get get = nullptr;
thread_local Get64 get64 = nullptr;
thread_local Query query = nullptr;
// Only call during probe/create on a fresh context, before renderer initialization.
// GL error state belongs to the context, not to the last individual call.
bool setupOk(JNIEnv* env) {
    const GLenum error = glGetError();
    if (error == GL_NO_ERROR) return true;
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "GPU timer setup GL error");
    return false;
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeProbe(JNIEnv*, jobject) {
    if (eglGetCurrentContext() == EGL_NO_CONTEXT) return JNI_FALSE;
    GLint count = 0;
    glGetIntegerv(GL_NUM_EXTENSIONS, &count);
    bool found = false;
    for (GLint i = 0; i < count; ++i) {
        const auto* s = glGetStringi(GL_EXTENSIONS, static_cast<GLuint>(i));
        if (s && std::strcmp(reinterpret_cast<const char*>(s), "GL_EXT_disjoint_timer_query") == 0) {
            found = true; break;
        }
    }
    if (!found) return JNI_FALSE;
    gen = proc<Gen>("glGenQueriesEXT");
    del = proc<Delete>("glDeleteQueriesEXT");
    begin = proc<Begin>("glBeginQueryEXT");
    end = proc<End>("glEndQueryEXT");
    get = proc<Get>("glGetQueryObjectuivEXT");
    get64 = proc<Get64>("glGetQueryObjectui64vEXT");
    query = proc<Query>("glGetQueryivEXT");
    if (!(gen && del && begin && end && get && get64 && query)) return JNI_FALSE;
    GLint bits = 0;
    query(elapsed, GL_QUERY_COUNTER_BITS_EXT, &bits);
    GLint ignored = 0;
    glGetIntegerv(disjoint, &ignored);
    return glGetError() == GL_NO_ERROR && bits > 0 ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeCreate(JNIEnv* env, jobject, jint n) {
    std::vector<GLuint> ids(n);
    gen(n, ids.data());
    if (!setupOk(env)) return nullptr;
    jintArray result = env->NewIntArray(n);
    if (!result) { del(n, ids.data()); return nullptr; }
    std::vector<jint> signedIds(ids.begin(), ids.end());
    env->SetIntArrayRegion(result, 0, n, signedIds.data());
    if (env->ExceptionCheck()) { del(n, ids.data()); return nullptr; }
    return result;
}
extern "C" JNIEXPORT void JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeDelete(JNIEnv* env, jobject, jintArray array) {
    const jsize n = env->GetArrayLength(array);
    std::vector<jint> signedIds(n);
    env->GetIntArrayRegion(array, 0, n, signedIds.data());
    if (env->ExceptionCheck()) return;
    std::vector<GLuint> ids(signedIds.begin(), signedIds.end());
    del(n, ids.data());
    // Teardown must not consume pending renderer errors.
}
extern "C" JNIEXPORT void JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeBegin(JNIEnv*, jobject, jint id) {
    begin(elapsed, static_cast<GLuint>(id));
}
extern "C" JNIEXPORT void JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeEnd(JNIEnv*, jobject) {
    end(elapsed);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeAvailable(JNIEnv*, jobject, jint id) {
    GLuint ready = 0;
    get(static_cast<GLuint>(id), GL_QUERY_RESULT_AVAILABLE, &ready);
    return ready == GL_TRUE ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeResultNs(JNIEnv*, jobject, jint id) {
    // Fail closed if the driver does not write the output, without clearing GL errors.
    GLuint64 ns = std::numeric_limits<GLuint64>::max();
    get64(static_cast<GLuint>(id), GL_QUERY_RESULT, &ns);
    return ns <= static_cast<GLuint64>(std::numeric_limits<jlong>::max())
        ? static_cast<jlong>(ns) : -1;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_rig_NativeGpuQueryBackend_nativeDisjoint(JNIEnv*, jobject) {
    GLint flag = 1; // If the driver fails to write, discard rather than publish.
    glGetIntegerv(disjoint, &flag);
    return flag ? JNI_TRUE : JNI_FALSE;
}

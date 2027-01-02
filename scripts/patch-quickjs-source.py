#!/usr/bin/env python3
from pathlib import Path
import sys

root = Path(sys.argv[1])
java = root / "quickjs/common/java/app/cash/quickjs/QuickJs.java"
native = root / "quickjs/common/native/quickjs-jni.cpp"
context_h = root / "quickjs/common/native/Context.h"
context_cpp = root / "quickjs/common/native/Context.cpp"

j = java.read_text()
anchor = """  @Nullable
  public Object execute(@NonNull byte[] bytecode) {
    return execute(context, bytecode);
  }
"""
addition = anchor + """
  /** Run one pending Promise job. Returns false when the queue is empty. */
  public boolean executePendingJob() {
    if (context == 0) throw new IllegalStateException("QuickJs instance is closed");
    return executePendingJobNative(context);
  }
"""
if "public boolean executePendingJob()" not in j:
    if anchor not in j: raise SystemExit("QuickJs.java execute insertion anchor not found")
    j = j.replace(anchor, addition, 1)

timeout_anchor = """  /**
   * Release the native resources associated with this object."""
timeout_addition = """  /**
   * Set a monotonic execution deadline enforced by QuickJS between VM instructions.
   * Configure this before evaluating untrusted code.
   */
  public void setExecutionTimeout(long timeoutMs) {
    if (context == 0) throw new IllegalStateException("QuickJs instance is closed");
    if (timeoutMs <= 0) throw new IllegalArgumentException("timeoutMs must be positive");
    setExecutionTimeoutNative(context, timeoutMs);
  }

""" + timeout_anchor
if "public void setExecutionTimeout(long timeoutMs)" not in j:
    if timeout_anchor not in j: raise SystemExit("QuickJs.java timeout insertion anchor not found")
    j = j.replace(timeout_anchor, timeout_addition, 1)

native_declarations = "  private native byte[] compile(long context, String sourceCode, String fileName);"
if "private native boolean executePendingJobNative(long context);" not in j:
    if native_declarations not in j: raise SystemExit("QuickJs.java native declaration anchor not found")
    j = j.replace(native_declarations, "  private native boolean executePendingJobNative(long context);\n" + native_declarations, 1)
if "private native void setExecutionTimeoutNative(long context, long timeoutMs);" not in j:
    if native_declarations not in j: raise SystemExit("QuickJs.java native declaration anchor not found")
    j = j.replace(native_declarations, native_declarations + "\n  private native void setExecutionTimeoutNative(long context, long timeoutMs);", 1)
java.write_text(j)

c = native.read_text()
job_anchor = """extern "C" JNIEXPORT jbyteArray JNICALL
Java_app_cash_quickjs_QuickJs_compile"""
job_addition = """extern "C" JNIEXPORT jboolean JNICALL
Java_app_cash_quickjs_QuickJs_executePendingJobNative(JNIEnv* env, jobject thiz, jlong _context) {
  Context* context = reinterpret_cast<Context*>(_context);
  if (!context) {
    throwJavaException(env, "java/lang/NullPointerException",
                       "Null QuickJs context - did you close your QuickJs?");
    return JNI_FALSE;
  }
  JSContext* jobContext = nullptr;
  const int result = JS_ExecutePendingJob(context->jsRuntime, &jobContext);
  if (result < 0) {
    context->throwJsException(env, JS_EXCEPTION);
    return JNI_FALSE;
  }
  return result > 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_app_cash_quickjs_QuickJs_setExecutionTimeoutNative(JNIEnv* env, jobject thiz,
                                                         jlong _context, jlong timeout_ms) {
  Context* context = reinterpret_cast<Context*>(_context);
  if (!context) {
    throwJavaException(env, "java/lang/NullPointerException",
                       "Null QuickJs context - did you close your QuickJs?");
    return;
  }
  context->setExecutionTimeoutMs(static_cast<int64_t>(timeout_ms));
}

""" + job_anchor
if "Java_app_cash_quickjs_QuickJs_executePendingJobNative" not in c:
    if job_anchor not in c: raise SystemExit("quickjs-jni.cpp insertion anchor not found")
    c = c.replace(job_anchor, job_addition, 1)
native.write_text(c)

h = context_h.read_text()
h_anchor = "  JNIEnv* getEnv() const;"
if "void setExecutionTimeoutMs(int64_t timeoutMs);" not in h:
    if h_anchor not in h: raise SystemExit("Context.h method anchor not found")
    h = h.replace(h_anchor, "  void setExecutionTimeoutMs(int64_t timeoutMs);\n  bool isExecutionTimedOut() const;\n\n" + h_anchor, 1)
    h = h.replace("#include <jni.h>", "#include <jni.h>\n#include <chrono>\n#include <cstdint>", 1)
    h = h.replace("  JavaVM* javaVm;", "  std::chrono::steady_clock::time_point executionDeadline;\n  bool hasExecutionDeadline = false;\n  JavaVM* javaVm;", 1)
context_h.write_text(h)

cc = context_cpp.read_text()
finalize_anchor = """void jsFinalize(JSRuntime* jsRuntime, JSValue val) {
  auto context = reinterpret_cast<const Context*>(JS_GetRuntimeOpaque(jsRuntime));
  if (context) {
    delete reinterpret_cast<JavaObjectProxy*>(JS_GetOpaque(val, context->jsClassId));
  }
}
"""
finalize_addition = finalize_anchor + """
int jsExecutionInterruptHandler(JSRuntime* runtime, void* opaque) {
  auto context = reinterpret_cast<const Context*>(opaque);
  return context && context->isExecutionTimedOut() ? 1 : 0;
}
"""
if "jsExecutionInterruptHandler" not in cc:
    if finalize_anchor not in cc: raise SystemExit("Context.cpp interrupt handler anchor not found")
    cc = cc.replace(finalize_anchor, finalize_addition, 1)

constructor_anchor = "  JS_SetRuntimeOpaque(jsRuntime, this);\n}"
constructor_addition = """  JS_SetRuntimeOpaque(jsRuntime, this);
  JS_SetInterruptHandler(jsRuntime, jsExecutionInterruptHandler, this);
}

void Context::setExecutionTimeoutMs(int64_t timeoutMs) {
  if (timeoutMs <= 0) {
    hasExecutionDeadline = false;
    return;
  }
  executionDeadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeoutMs);
  hasExecutionDeadline = true;
}

bool Context::isExecutionTimedOut() const {
  return hasExecutionDeadline && std::chrono::steady_clock::now() >= executionDeadline;
}"""
if "void Context::setExecutionTimeoutMs" not in cc:
    if constructor_anchor not in cc: raise SystemExit("Context.cpp constructor anchor not found")
    cc = cc.replace(constructor_anchor, constructor_addition, 1)
context_cpp.write_text(cc)

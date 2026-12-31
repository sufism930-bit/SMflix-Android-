#!/usr/bin/env python3
from pathlib import Path
import sys
root = Path(sys.argv[1])
java = root / "quickjs/common/java/app/cash/quickjs/QuickJs.java"
native = root / "quickjs/common/native/quickjs-jni.cpp"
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
    return executePendingJob(context);
  }
"""
if "public boolean executePendingJob()" not in j:
    if anchor not in j: raise SystemExit("QuickJs.java insertion anchor not found")
    j = j.replace(anchor, addition, 1)
    method = "  private native Object execute(long context, byte[] bytecode);"
    if method not in j: raise SystemExit("QuickJs.java native declaration anchor not found")
    j = j.replace(method, method + "\n  private native boolean executePendingJob(long context);", 1)
java.write_text(j)
c = native.read_text()
anchor = """extern "C" JNIEXPORT jbyteArray JNICALL
Java_app_cash_quickjs_QuickJs_compile"""
addition = """extern "C" JNIEXPORT jboolean JNICALL
Java_app_cash_quickjs_QuickJs_executePendingJob(JNIEnv* env, jobject thiz, jlong _context) {
  Context* context = reinterpret_cast<Context*>(_context);
  if (!context) {
    throwJavaException(env, "java/lang/NullPointerException",
                       "Null QuickJs context - did you close your QuickJs?");
    return JNI_FALSE;
  }
  JSContext* jobContext = nullptr;
  const int result = JS_ExecutePendingJob(context->jsRuntime, &jobContext);
  if (result < 0) {
    JSContext* exceptionContext = jobContext != nullptr ? jobContext : context->jsContext;
    JSValue exception = JS_GetException(exceptionContext);
    context->throwJsException(env, exception);
    JS_FreeValue(exceptionContext, exception);
    return JNI_FALSE;
  }
  return result > 0 ? JNI_TRUE : JNI_FALSE;
}

"""
if "Java_app_cash_quickjs_QuickJs_executePendingJob" not in c:
    if anchor not in c: raise SystemExit("JNI insertion anchor not found")
    c = c.replace(anchor, addition + anchor, 1)
native.write_text(c)

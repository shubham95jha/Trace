package android.util

/**
 * Android's log for unit tests: the real one doesn't exist on the PC (every call throws "not mocked"), so code that
 * logs couldn't be tested. This one is found first and says nothing.
 */
@Suppress("unused", "UNUSED_PARAMETER")
object Log {
    @JvmStatic fun d(tag: String?, message: String?): Int = 0
    @JvmStatic fun d(tag: String?, message: String?, e: Throwable?): Int = 0
    @JvmStatic fun i(tag: String?, message: String?): Int = 0
    @JvmStatic fun i(tag: String?, message: String?, e: Throwable?): Int = 0
    @JvmStatic fun w(tag: String?, message: String?): Int = 0
    @JvmStatic fun w(tag: String?, message: String?, e: Throwable?): Int = 0
    @JvmStatic fun w(tag: String?, e: Throwable?): Int = 0
    @JvmStatic fun e(tag: String?, message: String?): Int = 0
    @JvmStatic fun e(tag: String?, message: String?, e: Throwable?): Int = 0
}

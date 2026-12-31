package com.smflix.android.core.common

/**
 * A small result contract shared by data and presentation layers.
 *
 * Keep platform types out of this type so domain code remains JVM-testable.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>

    data class Failure(
        val message: String,
        val cause: Throwable? = null,
    ) : AppResult<Nothing>

    data object Loading : AppResult<Nothing>
}

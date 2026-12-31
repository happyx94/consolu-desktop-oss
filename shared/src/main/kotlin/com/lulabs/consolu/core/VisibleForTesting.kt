package com.lulabs.consolu.core

/**
 * Marks a member that is public only so tests (unit tests and the real-window checks) can reach it. Production code
 * never sets or calls it.
 */
@MustBeDocumented
@Retention(AnnotationRetention.SOURCE)
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class VisibleForTesting

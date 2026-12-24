package com.patternspace.sdk.core

/** Shared between the SDK's own modules. It can change in any release, so do not use it in an app. */
@RequiresOptIn("Internal to the PatternSpace SDK. It can change in any release.")
@Retention(AnnotationRetention.BINARY)
public annotation class InternalPatternSpaceApi

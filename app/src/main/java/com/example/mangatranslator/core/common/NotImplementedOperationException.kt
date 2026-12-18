package com.example.mangatranslator.core.common

/**
 * Thrown when an engine or feature interface is invoked before its scheduled implementation phase.
 */
class NotImplementedOperationException(
    message: String
) : UnsupportedOperationException(message)

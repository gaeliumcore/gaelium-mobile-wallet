package io.gaelium.wallet.ui.common

const val MIN_PASSWORD_LENGTH = 10

fun zeroAll(vararg arrays: CharArray) {
    arrays.forEach { it.fill('\u0000') }
}

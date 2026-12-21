@file:JsModule("@moneymanager/sqlite-worker/snapshot")
@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.core.strategy

import org.khronos.webgl.Int8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.Promise

internal external fun openSnapshot(
    bytes: Int8Array,
    ratio: (String?, String?) -> String?,
): Promise<Snapshot>

internal external interface Snapshot : JsAny {
    fun query(sql: String): Result

    fun close()
}

internal external interface Result : JsAny {
    val columns: JsArray<JsString>
    val rows: JsArray<JsArray<JsString?>>
}

package com.moneymanager.rest

import kotlinx.serialization.Serializable

/** A query parameter sent with a request: [value] is static, else [dynamicSource] says where it comes from. */
@Serializable
data class ApiQueryParam(
    val name: String,
    val value: String? = null,
    val dynamicSource: String? = null,
) : Comparable<ApiQueryParam> {
    override fun compareTo(other: ApiQueryParam): Int = compareValuesBy(this, other, { it.name }, { it.value }, { it.dynamicSource })
}

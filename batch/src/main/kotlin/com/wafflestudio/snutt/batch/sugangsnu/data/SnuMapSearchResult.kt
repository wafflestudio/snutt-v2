package com.wafflestudio.snutt.batch.sugangsnu.data

import com.fasterxml.jackson.annotation.JsonProperty

data class SnuMapSearchResult(
    @param:JsonProperty("search_list")
    val searchList: List<SnuMapSearchItem>,
)

data class SnuMapSearchItem(
    @param:JsonProperty("lat_val")
    val latVal: Double?,
    @param:JsonProperty("lon_val")
    val lonVal: Double?,
    @param:JsonProperty("vil_dong_nm")
    val vilDongNm: String?,
    @param:JsonProperty("name")
    val name: String,
    @param:JsonProperty("ename")
    val ename: String? = null,
    @param:JsonProperty("con_type")
    val conType: String,
    @param:JsonProperty("fac_type")
    val facType: String,
)

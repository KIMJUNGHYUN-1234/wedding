package com.junghyun.koreatvplayer

/**
 * 재생목록의 채널 한 개.
 * [userAgent], [referer] 는 #EXTVLCOPT 또는 #EXTINF 속성에서 읽은 HTTP 헤더 값
 * (예: TV조선 Referer, WBC 복지TV Chrome User-Agent).
 */
data class Channel(
    val name: String,
    val url: String,
    val group: String,
    val tvgId: String,
    val logo: String?,
    val userAgent: String?,
    val referer: String?
)

/** 카테고리 "전체" 탭 이름 */
const val CATEGORY_ALL = "전체"

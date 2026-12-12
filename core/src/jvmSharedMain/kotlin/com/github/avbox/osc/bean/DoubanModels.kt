package com.github.avbox.osc.bean

/** 豆瓣短评（详情页「豆瓣短评」横滑区块用）。 */
data class DoubanComment(
    /** 评论正文；纯星级无文字时为空串。 */
    val content: String,
    val author: String,
    val avatar: String,
    /** "2026-12-09" 形式的日期。 */
    val date: String,
    /** 星级 0~5；0 表示用户未评分。 */
    val starCount: Int,
    /** 「有用」票数。 */
    val usefulCount: Int,
)

/**
 * 豆瓣条目详情（rexxar subject 接口）：TMDB 不可用或没信息时的补充数据源。
 * [score] 形如 "8.4"，未评分/接口未回为 null。
 */
data class DoubanSubject(
    val score: String?,
    val genres: List<String>,
    /** 演员名单（该接口仅回名字，不带头像）。 */
    val actors: List<String>,
    /** 简介；TMDB overview 与源站简介都缺失时兜底。 */
    val intro: String,
)

/**
 * 豆瓣条目聚合结果（详情页豆瓣区块用）。
 * [subjectId] 为空串表示源数据与接口都未解析出豆瓣条目（此时区块隐藏，仅 Hero 可能展示源自带评分）。
 * [score] 形如 "8.4"；优先取源站 vod_douban_score，缺失时由接口回填。
 * [genres]/[actors]/[intro] 供 TMDB 缺失时回退展示。
 */
data class DoubanSubjectInfo(
    val subjectId: String,
    val score: String?,
    val comments: List<DoubanComment>,
    val genres: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val intro: String = "",
)

package com.github.avbox.osc.bean

import com.google.gson.annotations.SerializedName
import java.io.Serializable
import java.util.ArrayList

class AbsSortJson : Serializable {

    @JvmField
    @SerializedName(value = "class")
    var classes: ArrayList<AbsJsonClass?>? = null

    @JvmField
    @SerializedName(value = "list")
    var list: ArrayList<AbsJson.AbsJsonVod>? = null

    fun toAbsSortXml(): AbsSortXml {
        val absSortXml = AbsSortXml()
        val movieSort = MovieSort()
        movieSort.sortList = ArrayList()
        val classList = classes ?: ArrayList()
        classes = classList
        for (cls in classList) {
            val item: AbsJsonClass = cls ?: continue
            if (item.type_id == null || item.type_name == null) {
                continue
            }
            val sortData = MovieSort.SortData()
            sortData.id = item.type_id
            sortData.name = item.type_name
            sortData.flag = item.type_flag
            sortData.land = item.land
            sortData.circle = item.circle
            sortData.ratio = item.ratio
            movieSort.sortList?.add(sortData)
        }
        val vods = list
        if (!vods.isNullOrEmpty()) {
            val movie = Movie()
            val videos = ArrayList<Movie.Video>()
            for (vod in vods) {
                videos.add(vod.toXmlVideo())
            }
            movie.videoList = videos
            absSortXml.list = movie
        } else {
            absSortXml.list = null
        }
        absSortXml.classes = movieSort
        return absSortXml
    }

    /**
     * 分类项。
     *
     * 注意：**不能写成 `inner class`** —— Kotlin 的 inner class 会带一个外部实例参数，
     * 没有无参构造，Gson 在 JDK 21 上会直接抛
     * `Unable to create instance of class ... Registering an InstanceCreator ... may fix this problem`，
     * 导致整个分类解析失败（桌面端「切站点就报错」的根因）。静态嵌套类即可。
     */
    class AbsJsonClass : Serializable {
        @JvmField
        @SerializedName(value = "type_id", alternate = ["id"])
        var type_id: String? = null
        @JvmField
        @SerializedName(value = "type_name", alternate = ["name"])
        var type_name: String? = null
        @JvmField
        var type_flag: String? = null
        @JvmField
        var land: Int? = null
        @JvmField
        var circle: Int? = null
        @JvmField
        var ratio: Float? = null
    }
}

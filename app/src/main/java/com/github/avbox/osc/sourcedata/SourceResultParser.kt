package com.github.avbox.osc.sourcedata

import android.text.TextUtils

import com.github.avbox.osc.bean.AbsJson
import com.github.avbox.osc.bean.AbsSortJson
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.thoughtworks.xstream.XStream
import com.thoughtworks.xstream.io.xml.DomDriver
import kotlinx.coroutines.CancellationException


import java.util.ArrayList

class SourceResultParser(
    private val gson: Gson,
    private val searchResult: SourceChannel<AbsXml?>,
    private val detailResult: SourceChannel<AbsXml?>,
    private val pushDetailResolver: PushDetailResolver,
) {

    fun sortJson(result: SourceChannel<AbsSortXml?>?, json: String?): AbsSortXml? {
        if (TextUtils.isEmpty(json)) {
            return AbsSortJson().toAbsSortXml()
        }
        // 分类/筛选解析已下沉 :core 的 SourceJsonParser（与桌面端同一份实现）
        val data = SourceJsonParser.parseSort(gson, json)
        if (data == null) {
            val head = if (json == null) "null" else json.substring(0, Math.min(200, json.length))
            AppLog.i("echo--parse-fail-sortJson: head=$head")
        }
        return data
    }

    fun sortXml(result: SourceChannel<AbsSortXml?>?, xml: String?): AbsSortXml? {
        try {
            val xstream = requireNotNull(sortXStream.get()) { "sort xstream missing" }
            val data = xstream.fromXML(xml) as AbsSortXml
            for (sort in data.classes?.sortList.orEmpty()) {
                if (sort.filters == null) {
                    sort.filters = ArrayList()
                }
            }
            return data
        } catch (e: Exception) {
            val head = if (xml == null) "null" else xml.substring(0, Math.min(200, xml.length))
            AppLog.i("echo--parse-fail-sortXml: ex=$e head=$head")
            return null
        }
    }

    suspend fun xml(result: SourceChannel<AbsXml?>?, xml: String?, sourceKey: String?): AbsXml? {
        return xml(result, xml, sourceKey, "")
    }

    suspend fun xml(result: SourceChannel<AbsXml?>?, xml: String?, sourceKey: String?, searchToken: String?): AbsXml? {
        return xml(result, xml, sourceKey, searchToken, null)
    }

    suspend fun xml(result: SourceChannel<AbsXml?>?, xml: String?, sourceKey: String?, searchToken: String?, detailToken: Int?): AbsXml? {
        var text: String? = xml
        try {
            val xstream = requireNotNull(listXStream.get()) { "list xstream missing" }
            val original = requireNotNull(text) { "list xml missing" }
            if (original.contains("<year></year>")) {
                text = original.replace("<year></year>", "<year>0</year>")
            }
            val withYear = text
            if (withYear.contains("<state></state>")) {
                text = withYear.replace("<state></state>", "<state>0</state>")
            }
            var data = xstream.fromXML(text) as AbsXml
            SourceHelper.absXml(data, sourceKey, searchToken)
            data.detailToken = detailToken
            if (searchResult === result) {
                searchResult.postValue(data)
            } else if (result != null) {
                if (result === detailResult) {
                    data = pushDetailResolver.checkPush(data)
                    pushDetailResolver.checkThunder(data, 0)
                } else {
                    postSearchResult(result, data)
                }
            }
            return data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (result != null) {
                val head = if (text == null) "null" else text.substring(0, Math.min(200, text.length))
                AppLog.i("echo--parse-fail-xml:$sourceKey ex=$e head=$head")
            }
            if (searchResult === result) {
                postEmptySearchResult(result, sourceKey, searchToken)
            } else if (result != null) {
                if (result === detailResult) {
                    result.postValue(createEmptyDetail(sourceKey, detailToken))
                } else {
                    result.postValue(null)
                }
            }
            return null
        }
    }

    suspend fun json(result: SourceChannel<AbsXml?>?, json: String?, sourceKey: String?): AbsXml? {
        return json(result, json, sourceKey, "")
    }

    suspend fun json(result: SourceChannel<AbsXml?>?, json: String?, sourceKey: String?, searchToken: String?): AbsXml? {
        return json(result, json, sourceKey, searchToken, null)
    }

    suspend fun json(result: SourceChannel<AbsXml?>?, json: String?, sourceKey: String?, searchToken: String?, detailToken: Int?): AbsXml? {
        try {
            if (json == null || json.trim { it <= ' ' }.isEmpty()) {
                if (result != null) {
                    AppLog.i("echo--parse-empty-body:$sourceKey (站点返回空响应;JSON 型源(ac=detail)拿不到内容时常见,或该源实为 XML 类型)")
                }
                if (searchResult === result) {
                    postEmptySearchResult(result, sourceKey, searchToken)
                } else if (result === detailResult) {
                    result.postValue(createEmptyDetail(sourceKey, detailToken))
                } else if (result != null) {
                    result.postValue(null)
                }
                return null
            }
            val absJson = gson.fromJson<AbsJson>(json, object : TypeToken<AbsJson>() {}.type)
            if (absJson == null) {
                throw IllegalStateException("json 非空但解析不出对象: $json")
            }
            var data = absJson.toAbsXml()
            SourceJsonParser.normalizeUrls(data, sourceKey, searchToken)
            data.detailToken = detailToken
            if (searchResult === result) {
                searchResult.postValue(data)
            } else if (result != null) {
                if (result === detailResult) {
                    data = pushDetailResolver.checkPush(data)
                    pushDetailResolver.checkThunder(data, 0)
                } else {
                    postSearchResult(result, data)
                }
            }
            return data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (result != null) {
                val head = if (json == null) "null" else json.substring(0, Math.min(200, json.length))
                AppLog.i("echo--parse-fail-json:$sourceKey ex=$e head=$head")
            }
            if (searchResult === result) {
                postEmptySearchResult(result, sourceKey, searchToken)
            } else if (result != null) {
                if (result === detailResult) {
                    result.postValue(createEmptyDetail(sourceKey, detailToken))
                } else {
                    result.postValue(null)
                }
            }
            return null
        }
    }

    fun postEmptySearchResult(result: SourceChannel<AbsXml?>?, sourceKey: String?, searchToken: String?) {
        val data = AbsXml()
        data.sourceKey = sourceKey
        data.searchToken = searchToken
        if (searchResult === result) {
            searchResult.postValue(data)
        } else if (result != null) {
            postSearchResult(result, data)
        }
    }

    private fun createEmptyDetail(sourceKey: String?, detailToken: Int?): AbsXml {
        val data = AbsXml()
        data.sourceKey = sourceKey
        data.detailToken = detailToken
        return data
    }

    private fun postSearchResult(result: SourceChannel<AbsXml?>, data: AbsXml) {
        result.postValue(data)
    }

    companion object {

        private val sortXStream: ThreadLocal<XStream> = object : ThreadLocal<XStream>() {
            override fun initialValue(): XStream {
                val xstream = XStream(DomDriver())
                xstream.autodetectAnnotations(true)
                xstream.processAnnotations(AbsSortXml::class.java)
                xstream.ignoreUnknownElements()
                return xstream
            }
        }

        private val listXStream: ThreadLocal<XStream> = object : ThreadLocal<XStream>() {
            override fun initialValue(): XStream {
                val xstream = XStream(DomDriver())
                xstream.autodetectAnnotations(true)
                xstream.processAnnotations(AbsXml::class.java)
                xstream.ignoreUnknownElements()
                return xstream
            }
        }
    }
}

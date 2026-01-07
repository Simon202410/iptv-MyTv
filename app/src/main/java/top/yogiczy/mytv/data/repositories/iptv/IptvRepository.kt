package top.yogiczy.mytv.data.repositories.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yogiczy.mytv.data.entities.Iptv
import top.yogiczy.mytv.data.entities.IptvGroup
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvList
import top.yogiczy.mytv.data.repositories.FileCacheRepository
import top.yogiczy.mytv.data.repositories.iptv.parser.IptvParser
import top.yogiczy.mytv.utils.Logger

/**
 * 直播源获取
 */
class IptvRepository : FileCacheRepository("iptv.txt") {
    private val log = Logger.create(javaClass.simpleName)

    /**
     * 获取远程直播源数据
     */
    private suspend fun fetchSource(sourceUrl: String) = withContext(Dispatchers.IO) {
        log.d("获取远程直播源: $sourceUrl")

        val client = OkHttpClient()
        val request = Request.Builder().url(sourceUrl).build()

        try {
            with(client.newCall(request).execute()) {
                if (!isSuccessful) {
                    throw Exception("获取远程直播源失败: $code")
                }

                return@with body!!.string()
            }
        } catch (ex: Exception) {
            log.e("获取远程直播源失败", ex)
            throw Exception("获取远程直播源失败，请检查网络连接", ex)
        }
    }

    /**
     * 获取远程直播源列表（包含多个直播源URL，逗号分隔）
     */
    private suspend fun fetchSourceList(sourceListUrl: String): List<String> = withContext(Dispatchers.IO) {
        log.d("获取远程直播源列表: $sourceListUrl")

        val client = OkHttpClient()
        val request = Request.Builder().url(sourceListUrl).build()

        try {
            with(client.newCall(request).execute()) {
                if (!isSuccessful) {
                    throw Exception("获取远程直播源列表失败: $code")
                }

                val content = body!!.string().trim()
                // 按逗号分隔，过滤空字符串
                val urls = content.split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                log.d("获取到 ${urls.size} 个直播源地址")
                return@with urls
            }
        } catch (ex: Exception) {
            log.e("获取远程直播源列表失败", ex)
            throw Exception("获取远程直播源列表失败，请检查网络连接", ex)
        }
    }

    /**
     * 简化规则
     */
    private fun simplifyTest(group: IptvGroup, iptv: Iptv): Boolean {
        val nameLower = iptv.name.lowercase()
        // 支持多种CCTV格式：CCTV-1、CCTV1、[HD]CCTV-1、央视等
        return nameLower.contains("cctv") ||
               nameLower.contains("央视") ||
               nameLower.contains("中央") ||
               nameLower.endsWith("卫视")
    }

    /**
     * 提取频道名中的CCTV数字
     */
    private fun extractCctvNumber(name: String): Int? {
        val nameLower = name.lowercase()
        // 匹配 cctv-1, cctv1, [HD]cctv-1 等格式
        val regex = Regex("cctv[\\s-]*(\\d+)")
        val matchResult = regex.find(nameLower)
        return matchResult?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * 判断是否是央视频道
     */
    private fun isCctvChannel(name: String): Boolean {
        val nameLower = name.lowercase()
        return nameLower.contains("cctv") ||
               nameLower.contains("央视") ||
               nameLower.contains("中央电视台")
    }

    /**
     * 判断是否是卫视频道
     */
    private fun isSatelliteChannel(name: String): Boolean {
        return name.endsWith("卫视")
    }

    /**
     * 对频道列表进行排序：央视优先（按数字顺序），然后卫视，最后其他频道
     */
    private fun sortIptvList(iptvList: List<Iptv>): List<Iptv> {
        return iptvList.sortedWith(compareBy(
            // 第一优先级：央视 < 卫视 < 其他
            { iptv ->
                when {
                    isCctvChannel(iptv.name) -> 0
                    isSatelliteChannel(iptv.name) -> 1
                    else -> 2
                }
            },
            // 第二优先级：央视按数字排序，其他按名称排序
            { iptv ->
                if (isCctvChannel(iptv.name)) {
                    extractCctvNumber(iptv.name) ?: 9999
                } else {
                    null
                }
            },
            // 第三优先级：按名称字母顺序
            { iptv -> iptv.name }
        ))
    }

    /**
     * 获取直播源分组列表
     */
    suspend fun getIptvGroupList(
        sourceUrl: String,
        cacheTime: Long,
        simplify: Boolean = false,
    ): IptvGroupList {
        try {
            // 检查是否是源列表URL（包含多个直播源地址）
            if (sourceUrl.contains("iptv.foyuan.tech/iptv.txt") ||
                sourceUrl.endsWith("/iptv.txt") && sourceUrl.contains("foyuan")) {
                log.i("检测到源列表URL，将获取多个直播源")
                return getIptvGroupListFromMultipleSources(sourceUrl, cacheTime, simplify)
            }

            val sourceData = getOrRefresh(cacheTime) {
                fetchSource(sourceUrl)
            }

            val parser = IptvParser.instances.first { it.isSupport(sourceUrl, sourceData) }
            val groupList = parser.parse(sourceData)
            log.i("解析直播源完成：${groupList.size}个分组，${groupList.flatMap { it.iptvList }.size}个频道")

            // 对每个分组的频道列表进行排序
            val sortedGroupList = IptvGroupList(groupList.map { group ->
                IptvGroup(
                    name = group.name,
                    iptvList = IptvList(sortIptvList(group.iptvList))
                )
            })

            if (simplify) {
                return IptvGroupList(sortedGroupList.map { group ->
                    IptvGroup(
                        name = group.name, iptvList = IptvList(group.iptvList.filter { iptv ->
                            simplifyTest(group, iptv)
                        })
                    )
                }.filter { it.iptvList.isNotEmpty() })
            }

            return sortedGroupList
        } catch (ex: Exception) {
            log.e("获取直播源失败", ex)
            throw Exception(ex)
        }
    }

    /**
     * 获取源列表中的所有直播源URL
     */
    suspend fun getSourceUrlList(sourceListUrl: String): List<String> {
        return try {
            if (sourceListUrl.contains("iptv.foyuan.tech/iptv.txt") ||
                sourceListUrl.endsWith("/iptv.txt") && sourceListUrl.contains("foyuan")) {
                fetchSourceList(sourceListUrl)
            } else {
                // 单个源就返回它自己
                listOf(sourceListUrl)
            }
        } catch (ex: Exception) {
            log.e("获取源列表失败", ex)
            listOf(sourceListUrl) // 失败时返回原URL
        }
    }

    /**
     * 从多个直播源获取并合并频道列表
     */
    private suspend fun getIptvGroupListFromMultipleSources(
        sourceListUrl: String,
        cacheTime: Long,
        simplify: Boolean = false,
    ): IptvGroupList = withContext(Dispatchers.IO) {
        try {
            // 获取所有直播源URL
            val sourceUrls = fetchSourceList(sourceListUrl)

            if (sourceUrls.isEmpty()) {
                log.w("源列表为空")
                return@withContext IptvGroupList(emptyList())
            }

            // 从每个源获取频道列表
            val allGroupLists = mutableListOf<IptvGroupList>()

            for ((index, url) in sourceUrls.withIndex()) {
                try {
                    log.d("正在获取第 ${index + 1}/${sourceUrls.size} 个直播源: $url")
                    val sourceData = fetchSource(url)
                    val parser = IptvParser.instances.first { it.isSupport(url, sourceData) }
                    val groupList = parser.parse(sourceData)
                    allGroupLists.add(groupList)
                    log.i("成功解析第 ${index + 1} 个源：${groupList.size}个分组，${groupList.flatMap { it.iptvList }.size}个频道")
                } catch (ex: Exception) {
                    log.e("获取第 ${index + 1} 个直播源失败: $url", ex)
                    // 继续处理其他源
                }
            }

            if (allGroupLists.isEmpty()) {
                throw Exception("所有直播源均获取失败")
            }

            // 合并所有频道列表
            val mergedGroups = mutableMapOf<String, MutableList<Iptv>>()

            for (groupList in allGroupLists) {
                for (group in groupList) {
                    val iptvList = mergedGroups.getOrPut(group.name) { mutableListOf() }
                    iptvList.addAll(group.iptvList)
                }
            }

            // 去重：相同频道名的保留第一个，并对每个分组的频道进行排序
            val deduplicatedGroups = mergedGroups.map { (groupName, iptvList) ->
                val uniqueIptvMap = mutableMapOf<String, Iptv>()
                for (iptv in iptvList) {
                    if (!uniqueIptvMap.containsKey(iptv.name)) {
                        uniqueIptvMap[iptv.name] = iptv
                    }
                }
                // 对频道列表进行排序
                IptvGroup(name = groupName, iptvList = IptvList(sortIptvList(uniqueIptvMap.values.toList())))
            }

            val resultGroupList = IptvGroupList(deduplicatedGroups)

            log.i("合并完成：共 ${resultGroupList.size} 个分组，${resultGroupList.flatMap { it.iptvList }.size} 个频道（已去重）")

            if (simplify) {
                return@withContext IptvGroupList(resultGroupList.map { group ->
                    IptvGroup(
                        name = group.name, iptvList = IptvList(group.iptvList.filter { iptv ->
                            simplifyTest(group, iptv)
                        })
                    )
                }.filter { it.iptvList.isNotEmpty() })
            }

            return@withContext resultGroupList
        } catch (ex: Exception) {
            log.e("从多个源获取直播源失败", ex)
            throw Exception(ex)
        }
    }
}
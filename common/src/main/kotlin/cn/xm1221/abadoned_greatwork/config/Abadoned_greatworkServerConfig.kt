package cn.xm1221.abadoned_greatwork.config

import dev.architectury.event.events.common.PlayerEvent
import me.shedaniel.autoconfig.AutoConfig
import me.shedaniel.autoconfig.ConfigData
import me.shedaniel.autoconfig.ConfigHolder
import me.shedaniel.autoconfig.annotation.Config
import me.shedaniel.autoconfig.annotation.ConfigEntry.Category
import me.shedaniel.autoconfig.annotation.ConfigEntry.Gui.Tooltip
import me.shedaniel.autoconfig.annotation.ConfigEntry.Gui.TransitiveObject
import me.shedaniel.autoconfig.serializer.PartitioningSerializer
import me.shedaniel.autoconfig.serializer.PartitioningSerializer.GlobalData
import me.shedaniel.autoconfig.serializer.Toml4jConfigSerializer
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.world.InteractionResult
import cn.xm1221.abadoned_greatwork.Abadoned_greatwork
import cn.xm1221.abadoned_greatwork.networking.msg.MsgSyncConfigS2C

object Abadoned_greatworkServerConfig {
    @JvmStatic
    lateinit var holder: ConfigHolder<GlobalConfig>

    @JvmStatic
    val config get() = syncedServerConfig ?: holder.config.server

    // only used on the client
    private var syncedServerConfig: ServerConfig? = null

    fun init() {
        holder = AutoConfig.register(
            GlobalConfig::class.java,
            PartitioningSerializer.wrap(::Toml4jConfigSerializer),
        )

        // prevent this holder from saving the server config; that happens in the client config gui
        holder.registerSaveListener { _, _ -> InteractionResult.FAIL }

        // 统一在公共初始化注册同步，确保专用服与局域网联机（Open to LAN）都能向加入的玩家同步配置
        PlayerEvent.PLAYER_JOIN.register { player ->
            MsgSyncConfigS2C(holder.config.server).sendToPlayer(player)
        }
    }

    fun initServer() {
        // 已在 init() 统一注册玩家加入同步
    }

    fun onSyncConfig(serverConfig: ServerConfig?) {
        syncedServerConfig = serverConfig
    }

    @Config(name = Abadoned_greatwork.MODID)
    class GlobalConfig(
        @Category("server")
        @TransitiveObject
        val server: ServerConfig = ServerConfig(),
    ) : GlobalData()

    @Config(name = "server")
    class ServerConfig : ConfigData {
        /** 调试：探古之眼找到目标并转向完成后，向玩家发送其朝向与找到的目标位置 */
        @Tooltip
        var debugEyeLocating: Boolean = false

        /** 玩家笔记上限 */
        @Tooltip
        var maxEntriesPerPlayer: Int = 128

        /** 单条笔记最大页数 */
        @Tooltip
        var maxPagesPerEntry: Int = 32

        /** 单页最大文本字符数 */
        @Tooltip
        var maxTextPerPage: Int = 4096

        /** 是否允许玩家在笔记中使用 patchouli:link 外部链接页 */
        @Tooltip
        var allowExternalLinks: Boolean = true

        /** 写入笔记残页时每页消耗的纸数量 */
        @Tooltip
        var paperPerPage: Int = 1

        fun encode(buf: FriendlyByteBuf) {
            buf.writeBoolean(debugEyeLocating)
            buf.writeVarInt(maxEntriesPerPlayer)
            buf.writeVarInt(maxPagesPerEntry)
            buf.writeVarInt(maxTextPerPage)
            buf.writeBoolean(allowExternalLinks)
            buf.writeVarInt(paperPerPage)
        }

        fun decode(buf: FriendlyByteBuf): ServerConfig {
            debugEyeLocating = buf.readBoolean()
            maxEntriesPerPlayer = buf.readVarInt()
            maxPagesPerEntry = buf.readVarInt()
            maxTextPerPage = buf.readVarInt()
            allowExternalLinks = buf.readBoolean()
            paperPerPage = buf.readVarInt()
            return this
        }
    }
}

package cn.xm1221.abadoned_greatwork.networking.msg

import cn.xm1221.abadoned_greatwork.ponder.data.PonderChunkHelper
import io.netty.buffer.Unpooled
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.server.level.ServerPlayer

/**
 * 服务端向客户端同步玩家笔记列表与不可在笔记中直接按 op_id 引用的受限图案列表（按字节分块发送）。
 */
data class MsgNoteLibrarySyncS2C(
    val sessionId: Int,
    val chunkIndex: Int,
    val lastChunk: Boolean,
    val data: ByteArray,
) : Abadoned_greatworkMessageS2C {

    companion object : Abadoned_greatworkMessageCompanion<MsgNoteLibrarySyncS2C> {
        override val type = MsgNoteLibrarySyncS2C::class.java

        fun sendChunked(
            player: ServerPlayer,
            entries: List<CompoundTag>,
            excludedActions: List<String>,
        ) {
            val bytes = encodePayload(entries, excludedActions)
            PonderChunkHelper.sendChunks(bytes) { sid, idx, last, slice ->
                MsgNoteLibrarySyncS2C(sid, idx, last, slice).sendToPlayer(player)
            }
        }

        private fun encodePayload(entries: List<CompoundTag>, excludedActions: List<String>): ByteArray {
            val buf = FriendlyByteBuf(Unpooled.buffer())
            buf.writeVarInt(entries.size)
            for (tag in entries) {
                buf.writeNbt(tag)
            }
            buf.writeVarInt(excludedActions.size)
            for (id in excludedActions) {
                buf.writeUtf(id, 256)
            }
            val bytes = ByteArray(buf.readableBytes())
            buf.readBytes(bytes)
            buf.release()
            return bytes
        }

        fun decodePayload(bytes: ByteArray): Pair<List<CompoundTag>, List<String>> {
            val buf = FriendlyByteBuf(Unpooled.wrappedBuffer(bytes))
            try {
                val count = buf.readVarInt()
                val entries = ArrayList<CompoundTag>(count.coerceAtLeast(0))
                repeat(count) {
                    entries.add(buf.readNbt() ?: CompoundTag())
                }
                val exCount = buf.readVarInt()
                val excluded = ArrayList<String>(exCount.coerceAtLeast(0))
                repeat(exCount) {
                    excluded.add(buf.readUtf(256))
                }
                return entries to excluded
            } finally {
                buf.release()
            }
        }

        override fun decode(buf: FriendlyByteBuf): MsgNoteLibrarySyncS2C = MsgNoteLibrarySyncS2C(
            sessionId = buf.readInt(),
            chunkIndex = buf.readInt(),
            lastChunk = buf.readBoolean(),
            data = buf.readByteArray(),
        )

        override fun MsgNoteLibrarySyncS2C.encode(buf: FriendlyByteBuf) {
            buf.writeInt(sessionId)
            buf.writeInt(chunkIndex)
            buf.writeBoolean(lastChunk)
            buf.writeByteArray(data)
        }
    }
}

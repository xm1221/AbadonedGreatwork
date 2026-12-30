package cn.xm1221.abadoned_greatwork.forge

import cn.xm1221.abadoned_greatwork.Abadoned_greatworkClient
import cn.xm1221.abadoned_greatwork.block.entity.AmbitAnchorBlockEntity
import cn.xm1221.abadoned_greatwork.block.entity.MediaPoolBlockEntity
import cn.xm1221.abadoned_greatwork.block.entity.TruthCrystalBlockEntity
import cn.xm1221.abadoned_greatwork.block.entity.WaveTransmitterBlockEntity
import cn.xm1221.abadoned_greatwork.client.gui.skin.GuiSkinLoader
import cn.xm1221.abadoned_greatwork.client.ponder.PonderKeybinds
import cn.xm1221.abadoned_greatwork.client.renderer.AmbitAnchorBlockEntityRenderer
import cn.xm1221.abadoned_greatwork.client.renderer.AmbitBoundaryRenderer
import cn.xm1221.abadoned_greatwork.client.renderer.MediaPoolBlockEntityRenderer
import cn.xm1221.abadoned_greatwork.client.renderer.TruthCrystalBlockEntityRenderer
import cn.xm1221.abadoned_greatwork.client.renderer.WaveTransmitterBlockEntityRenderer
import cn.xm1221.abadoned_greatwork.registry.Abadoned_greatworkBlockEntities
import cn.xm1221.abadoned_greatwork.registry.Abadoned_greatworkBlocks
import cn.xm1221.abadoned_greatwork.registry.Abadoned_greatworkEntityTypes
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.ThrownItemRenderer
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory
import net.minecraftforge.client.event.EntityRenderersEvent
import net.minecraftforge.client.event.RegisterColorHandlersEvent
import net.minecraftforge.client.event.RegisterKeyMappingsEvent
import net.minecraftforge.client.event.RenderLevelStageEvent
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent
import thedarkcolour.kotlinforforge.forge.LOADING_CONTEXT

object ForgeAbadoned_greatworkClient {
    fun registerModBusEvents(modBus: IEventBus) {
        // 尽早注册客户端资源重载监听，避免错过 RegisterClientReloadListenersEvent
        GuiSkinLoader.init()

        modBus.addListener { e: RegisterKeyMappingsEvent ->
            for (bind in PonderKeybinds.allBinds()) {
                e.register(bind)
            }
        }
        modBus.addListener { e: EntityRenderersEvent.RegisterRenderers ->
            for (type in listOf(
                Abadoned_greatworkEntityTypes.EYE_OF_LOCATING,
                Abadoned_greatworkEntityTypes.EYE_OF_TRACKING,
                Abadoned_greatworkEntityTypes.EYE_OF_WAYPOINT,
            )) {
                e.registerEntityRenderer(type.value) { ctx -> ThrownItemRenderer(ctx) }
            }
            @Suppress("UNCHECKED_CAST")
            e.registerBlockEntityRenderer(
                Abadoned_greatworkBlockEntities.TRUTH_CRYSTAL.value as BlockEntityType<TruthCrystalBlockEntity>
            ) { ctx -> TruthCrystalBlockEntityRenderer(ctx) }
            @Suppress("UNCHECKED_CAST")
            e.registerBlockEntityRenderer(
                Abadoned_greatworkBlockEntities.WAVE_TRANSMITTER.value as BlockEntityType<WaveTransmitterBlockEntity>
            ) { ctx -> WaveTransmitterBlockEntityRenderer(ctx) }
            @Suppress("UNCHECKED_CAST")
            e.registerBlockEntityRenderer(
                Abadoned_greatworkBlockEntities.MEDIA_POOL.value as BlockEntityType<MediaPoolBlockEntity>
            ) { ctx -> MediaPoolBlockEntityRenderer(ctx) }
            @Suppress("UNCHECKED_CAST")
            e.registerBlockEntityRenderer(
                Abadoned_greatworkBlockEntities.AMBIT_ANCHOR.value as BlockEntityType<AmbitAnchorBlockEntity>
            ) { ctx -> AmbitAnchorBlockEntityRenderer(ctx) }
        }
        modBus.addListener { e: RegisterColorHandlersEvent.Block ->
            e.register(
                Abadoned_greatworkClient.multiDirectrixPBlockColor(),
                Abadoned_greatworkBlocks.MULTI_DIRECTRIX_P.value,
            )
        }
    }

    fun init(event: FMLClientSetupEvent) {
        event.enqueueWork {
            Abadoned_greatworkClient.init(registerBlockTints = false)
            LOADING_CONTEXT.registerExtensionPoint(ConfigScreenFactory::class.java) {
                ConfigScreenFactory { _, parent -> Abadoned_greatworkClient.getConfigScreen(parent) }
            }
            MinecraftForge.EVENT_BUS.addListener { e: RenderLevelStageEvent ->
                if (e.stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return@addListener
                val bufferSource = Minecraft.getInstance().renderBuffers().bufferSource()
                AmbitBoundaryRenderer.render(
                    poseStack = e.poseStack,
                    bufferSource = bufferSource,
                    cameraPos = e.camera.position,
                    partialTick = e.partialTick,
                )
            }
        }
    }
}

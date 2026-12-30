package cn.xm1221.abadoned_greatwork.forge

import dev.architectury.platform.forge.EventBuses
import cn.xm1221.abadoned_greatwork.Abadoned_greatwork
import cn.xm1221.abadoned_greatwork.forge.datagen.ForgeAbadoned_greatworkDatagen
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.loading.FMLEnvironment
import thedarkcolour.kotlinforforge.forge.MOD_BUS

@Mod(Abadoned_greatwork.MODID)
class ForgeAbadoned_greatwork {
    init {
        MOD_BUS.apply {
            EventBuses.registerModEventBus(Abadoned_greatwork.MODID, this)
            if (FMLEnvironment.dist == Dist.CLIENT) {
                addListener(ForgeAbadoned_greatworkClient::init)
                ForgeAbadoned_greatworkClient.registerModBusEvents(this)
            }
            addListener(ForgeAbadoned_greatworkDatagen::init)
            addListener(ForgeAbadoned_greatworkServer::init)
        }
        Abadoned_greatwork.init()
    }
}

package cn.xm1221.abadoned_greatwork.block

import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.PressurePlateBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockSetType

class SlateStairBlock(baseState: BlockState, properties: Properties) : StairBlock(baseState, properties)

class SlateButtonBlock(properties: Properties) : ButtonBlock(properties, BlockSetType.STONE, 20, false)

class SlatePressurePlateBlock(properties: Properties) :
    PressurePlateBlock(Sensitivity.MOBS, properties, BlockSetType.STONE)

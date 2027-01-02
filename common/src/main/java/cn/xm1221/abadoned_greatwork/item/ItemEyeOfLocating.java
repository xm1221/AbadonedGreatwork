package cn.xm1221.abadoned_greatwork.item;

import cn.xm1221.abadoned_greatwork.config.Abadoned_greatworkServerConfig;
import cn.xm1221.abadoned_greatwork.entity.EyeOfLocating;
import cn.xm1221.abadoned_greatwork.locating.LocatingService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 探古之眼物品 —— 仿末影之眼：右键抛出。
 * 抛出后立即在原地生成「探寻态」探古之眼盘旋搜寻目标：
 * 找到则飞向目标（80% 掉回物品 / 20% 碎裂），找不到则原地碎裂并提示。
 * <p>
 * 若物品 NBT 带有 "TargetId" 与 "IsStructure"，则狩猎该目标；否则从全注册表随机挑选群系或结构。
 */
public class ItemEyeOfLocating extends Item {

    public static final String KEY_TARGET_ID = "TargetId";
    public static final String KEY_IS_STRUCTURE = "IsStructure";

    public ItemEyeOfLocating(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> components,
                                TooltipFlag flag) {
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(KEY_TARGET_ID)) {
            String id = tag.getString(KEY_TARGET_ID);
            boolean isStructure = tag.getBoolean(KEY_IS_STRUCTURE);
            String key = isStructure
                ? "text.abadoned_greatwork.biome_iota.structure"
                : "text.abadoned_greatwork.biome_iota.biome";
            components.add(Component.translatable(key,
                Component.literal(id).withStyle(ChatFormatting.AQUA)));
        } else {
            components.add(Component.translatable("text.abadoned_greatwork.eye.random")
                .withStyle(ChatFormatting.GOLD));
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(stack, true);
        }
        ServerLevel serverLevel = (ServerLevel) level;

        // 目标：物品 NBT 指定，否则从全注册表随机挑选群系或结构（允许跨维度目标直接碎裂）
        ResourceLocation id;
        boolean isStructure;
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(KEY_TARGET_ID)) {
            id = ResourceLocation.tryParse(tag.getString(KEY_TARGET_ID));
            isStructure = tag.getBoolean(KEY_IS_STRUCTURE);
            if (id == null) {
                id = new ResourceLocation("minecraft", "plains");
                isStructure = false;
            }
        } else {
            var pair = randomTarget(serverLevel);
            id = pair.getFirst();
            isStructure = pair.getSecond();
        }

        String ownerKey = LocatingService.ownerKeyForPlayer(player.getUUID());
        var guard = LocatingService.checkCanSubmit(serverLevel.getServer(), ownerKey, isStructure);
        if (!guard.getAllowed() && guard.getReason() != null) {
            if (player instanceof ServerPlayer sp) {
                sp.sendSystemMessage(formatBlockedMessage(guard));
            }
            player.getCooldowns().addCooldown(this, Math.max(20, guard.getRemainingTicks()));
            return InteractionResultHolder.fail(stack);
        }

        int cooldownTicks = Math.max(20, Math.min(Abadoned_greatworkServerConfig.getConfig().getLocateCooldownTicks(), 1200));
        player.getCooldowns().addCooldown(this, cooldownTicks);

        // 立即生成探寻态探古之眼（原地盘旋 -> 找到飞出 / 找不到碎裂）
        var eye = new EyeOfLocating(level, player.getX(), player.getY(0.5), player.getZ());
        eye.setItem(stack.copyWithCount(1));
        eye.setOwner(player.getUUID());
        level.addFreshEntity(eye);
        eye.beginAsyncSearch(serverLevel, player.blockPosition(), id, isStructure, ownerKey);

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.ENDER_EYE_LAUNCH, SoundSource.NEUTRAL,
            0.5f, 0.4f / (level.getRandom().nextFloat() * 0.4f + 0.8f));
        level.levelEvent(1003, player.blockPosition(), 0);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        return InteractionResultHolder.success(stack);
    }

    private static Component formatBlockedMessage(LocatingService.GuardResult guard) {
        var reason = guard.getReason();
        if (reason == LocatingService.BlockReason.DISABLED) {
            return Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_disabled");
        }
        if (reason == LocatingService.BlockReason.COOLDOWN) {
            String secs = String.format("%.1f", Math.max(1, guard.getRemainingTicks()) / 20.0);
            return Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_cooldown", secs);
        }
        if (reason == LocatingService.BlockReason.OWNER_BUSY) {
            return Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_owner_busy");
        }
        return Component.translatable("hexcasting.mishap.abadoned_greatwork.locate_server_busy");
    }

    /** 等概率随机挑选一个群系或结构（全注册表范围，抽到异维度目标将在探寻后碎裂） */
    private static com.mojang.datafixers.util.Pair<ResourceLocation, Boolean> randomTarget(Level level) {
        var access = ((ServerLevel) level).registryAccess();
        var rng = level.getRandom();
        if (rng.nextBoolean()) {
            var ids = access.registryOrThrow(Registries.STRUCTURE).keySet();
            var id = ids.stream().skip(rng.nextInt(Math.max(1, ids.size()))).findFirst()
                .orElse(new ResourceLocation("minecraft", "village_plains"));
            return com.mojang.datafixers.util.Pair.of(id, true);
        } else {
            var ids = access.registryOrThrow(Registries.BIOME).keySet();
            var id = ids.stream().skip(rng.nextInt(Math.max(1, ids.size()))).findFirst()
                .orElse(new ResourceLocation("minecraft", "plains"));
            return com.mojang.datafixers.util.Pair.of(id, false);
        }
    }
}

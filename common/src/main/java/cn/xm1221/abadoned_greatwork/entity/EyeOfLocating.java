package cn.xm1221.abadoned_greatwork.entity;

import cn.xm1221.abadoned_greatwork.config.Abadoned_greatworkServerConfig;
import cn.xm1221.abadoned_greatwork.entity.eye.AbstractEye;
import cn.xm1221.abadoned_greatwork.entity.eye.EyeTarget;
import cn.xm1221.abadoned_greatwork.locating.LocatingService;
import cn.xm1221.abadoned_greatwork.registry.Abadoned_greatworkEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 探古之眼 —— 支持「探寻态（原地悬停盘旋）」与「飞行态（找到后交由原版 EyeOfEnder 飞行）」。
 * <p>
 * 召唤后立即在原地盘旋，同时由 {@link LocatingService} 异步（群系）或分帧（结构）搜索目标：
 * <ul>
 *   <li>找到目标：退出探寻态，调用 {@link #aimAt(BlockPos)} 转向目标飞出（完全原版 80 tick 收尾：80% 掉物品 / 20% 碎裂）；</li>
 *   <li>未找到或超时：原地悬停片刻后播放碎裂特效并消散（不掉落物品），向召唤者提示未找到。</li>
 * </ul>
 */
public class EyeOfLocating extends EyeOfEnder implements AbstractEye {
    private static final EntityDataAccessor<Boolean> DATA_SEARCHING =
        SynchedEntityData.defineId(EyeOfLocating.class, EntityDataSerializers.BOOLEAN);

    private static final String KEY_TARGET_ID = "TargetId";
    private static final String KEY_IS_STRUCTURE = "IsStructure";
    private static final String KEY_SIGNAL_X = "SignalX";
    private static final String KEY_SIGNAL_Y = "SignalY";
    private static final String KEY_SIGNAL_Z = "SignalZ";
    private static final String KEY_OWNER = "Owner";
    private static final String KEY_SEARCHING = "Searching";

    /** 探寻态最大等待时长（tick，10 秒安全超时） */
    private static final int MAX_SEARCH_TICKS = 200;
    /** 即使极速返回未找到（如跨维度目标），也先原地盘旋的最小帧数，保证视觉反馈清晰 */
    private static final int MIN_FAIL_HOVER_TICKS = 10;

    private String targetId = "";
    private boolean isStructure = false;
    private boolean found = false;
    private UUID owner = null;
    private BlockPos signalTarget = null;

    private int searchTicks = 0;
    private boolean pendingFail = false;
    private double anchorY = Double.NaN;
    @Nullable
    private AtomicBoolean activeLocateHandle = null;

    /** 调试：找到目标后的计时，用于"转向完成"后发送消息 */
    private int foundTicks = 0;
    private boolean debugSent = false;

    public EyeOfLocating(EntityType<? extends EyeOfEnder> type, Level level) {
        super(type, level);
    }

    public EyeOfLocating(Level level, double x, double y, double z) {
        this(Abadoned_greatworkEntityTypes.EYE_OF_LOCATING.getValue(), level);
        this.setPos(x, y, z);
        this.anchorY = y;
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(DATA_SEARCHING, false);
    }

    public boolean isSearching() {
        return this.entityData.get(DATA_SEARCHING);
    }

    private void setSearching(boolean searching) {
        this.entityData.set(DATA_SEARCHING, searching);
    }

    @Override
    public void setTarget(EyeTarget target) {
        if (target instanceof EyeTarget.BiomeStructure bs) {
            this.setTarget(bs.id(), bs.isStructure());
        }
    }

    /** 写入目标信息到实体与携带物品 NBT（不改变探寻/找到状态） */
    public void setTarget(ResourceLocation id, boolean isStructure) {
        this.targetId = id.toString();
        this.isStructure = isStructure;
        var stack = this.getItem();
        if (!stack.isEmpty()) {
            stack.getOrCreateTag().putString(KEY_TARGET_ID, this.targetId);
            stack.getOrCreateTag().putBoolean(KEY_IS_STRUCTURE, this.isStructure);
            this.setItem(stack);
        }
    }

    /**
     * 启动异步/分帧探寻态：实体原地盘旋，待 {@link LocatingService} 返回结果后转入飞行或碎裂。
     */
    public void beginAsyncSearch(ServerLevel level, BlockPos origin, ResourceLocation id, boolean isStructure, String ownerKey) {
        this.setTarget(id, isStructure);
        this.found = false;
        this.pendingFail = false;
        this.searchTicks = 0;
        this.anchorY = this.getY();
        this.setDeltaMovement(Vec3.ZERO);
        this.setSearching(true);

        this.activeLocateHandle = LocatingService.submitLocate(
            level,
            origin,
            id,
            isStructure,
            ownerKey,
            resultPos -> {
                if (this.isRemoved()) {
                    return;
                }
                if (resultPos != null) {
                    this.onSearchSucceeded(resultPos);
                } else {
                    this.pendingFail = true;
                }
            }
        );
    }

    private void onSearchSucceeded(BlockPos pos) {
        this.activeLocateHandle = null;
        this.found = true;
        this.pendingFail = false;
        this.setSearching(false);
        this.aimAt(pos);
        this.playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 0.9F, 1.15F);
    }

    private void shatterNotFound() {
        this.activeLocateHandle = null;
        this.setSearching(false);
        if (this.owner != null && this.level() instanceof ServerLevel sl) {
            var player = sl.getPlayerByUUID(this.owner);
            if (player instanceof ServerPlayer sp) {
                sp.sendSystemMessage(Component.translatable("hexcasting.mishap.not_found", this.targetId));
            }
        }
        this.playSound(SoundEvents.ENDER_EYE_DEATH, 1.0F, 1.0F);
        this.level().levelEvent(2003, this.blockPosition(), 0);
        this.discard();
    }

    @Override
    public void setOwner(UUID owner) {
        this.owner = owner;
    }

    @Override
    public void launchToward(Vec3 direction) {
        this.found = true;
        this.setSearching(false);
        this.signalTarget = BlockPos.containing(this.position().add(direction));
        this.signalTo(this.signalTarget);
    }

    /** 瞄准已确定的目标（完全原版：signalTo 一次，向目标方向飞 12 格后悬停） */
    public void aimAt(BlockPos pos) {
        this.found = true;
        this.setSearching(false);
        this.signalTarget = pos;
        this.signalTo(pos);
    }

    @Override
    public boolean hasFoundTarget() {
        return this.found;
    }

    @Override
    public void remove(RemovalReason reason) {
        if (this.activeLocateHandle != null) {
            this.activeLocateHandle.set(true);
            this.activeLocateHandle = null;
        }
        super.remove(reason);
    }

    @Override
    public void tick() {
        if (this.isSearching()) {
            this.tickSearching();
            return;
        }
        if (!this.level().isClientSide) {
            // 调试：转向完成后（约 25 tick），向召唤者发送朝向与目标位置
            if (this.found && !this.debugSent && ++this.foundTicks >= 25) {
                this.debugSent = true;
                this.sendDebugFound();
            }
        }
        // 完全照搬原版：速度驱动、朝向跟随、粒子、life>80 后按原版生命周期结尾（80% 掉物品 / 20% 碎裂）
        super.tick();
    }

    /** 探寻态：原地轻微上下浮动与自转 + 末影/附魔粒子，不消耗原版 80 tick 飞行寿命 */
    private void tickSearching() {
        this.baseTick();
        if (Double.isNaN(this.anchorY)) {
            this.anchorY = this.getY();
        }
        this.searchTicks++;
        double bob = Math.sin(this.searchTicks * 0.25) * 0.12;
        this.setPos(this.getX(), this.anchorY + 0.35 + bob, this.getZ());
        this.setDeltaMovement(Vec3.ZERO);
        this.setYRot((this.getYRot() + 14.0F) % 360.0F);

        if (this.level().isClientSide) {
            double angle = this.searchTicks * 0.45;
            double rx = Math.cos(angle) * 0.42;
            double rz = Math.sin(angle) * 0.42;
            this.level().addParticle(
                ParticleTypes.PORTAL,
                this.getX() + rx,
                this.getY() + 0.1,
                this.getZ() + rz,
                -rx * 0.15,
                0.05,
                -rz * 0.15
            );
            if ((this.searchTicks & 1) == 0) {
                this.level().addParticle(
                    ParticleTypes.ENCHANT,
                    this.getX() - rx,
                    this.getY() + 0.2,
                    this.getZ() - rz,
                    0.0,
                    0.06,
                    0.0
                );
            }
            return;
        }

        // 重载后的孤儿探寻态（已无在途句柄且未收到失败）或超时：平稳碎裂清理
        if (this.pendingFail && this.searchTicks >= MIN_FAIL_HOVER_TICKS) {
            this.shatterNotFound();
            return;
        }
        if ((this.activeLocateHandle == null && !this.pendingFail && this.searchTicks >= MIN_FAIL_HOVER_TICKS)
            || this.searchTicks >= MAX_SEARCH_TICKS) {
            this.shatterNotFound();
        }
    }

    /**
     * @deprecated 请使用 {@link LocatingService#submitLocate} 进行异步/分帧安全搜索。
     * 保留此方法仅为兼容旧调用，已改为使用配置中的安全步长与受限半径。
     */
    @Deprecated
    @Nullable
    public static BlockPos searchTarget(ServerLevel level, BlockPos from, ResourceLocation id, boolean isStructure) {
        var cfg = Abadoned_greatworkServerConfig.getConfig();
        if (isStructure) {
            if (!cfg.getAllowStructureLocate()) {
                return null;
            }
            var holder = level.registryAccess().registryOrThrow(Registries.STRUCTURE)
                .getHolder(ResourceKey.create(Registries.STRUCTURE, id)).orElse(null);
            if (holder == null) {
                return null;
            }
            int safeRadius = Math.max(4, Math.min(cfg.getStructureSearchRadius(), 48));
            var found = level.getChunkSource().getGenerator().findNearestMapStructure(
                level, HolderSet.direct(List.of(holder)), from, safeRadius, false);
            return found != null ? found.getFirst() : null;
        } else {
            if (!cfg.getAllowBiomeLocate()) {
                return null;
            }
            var key = ResourceKey.create(Registries.BIOME, id);
            int radius = Math.max(64, Math.min(cfg.getBiomeSearchRadius(), 6400));
            int hStep = Math.max(8, Math.min(cfg.getBiomeHorizontalStep(), 128));
            int vStep = Math.max(16, Math.min(cfg.getBiomeVerticalStep(), 128));
            var found = level.findClosestBiome3d(
                h -> h.unwrapKey().map(k -> k.equals(key)).orElse(false),
                from, radius, hStep, vStep);
            return found != null ? found.getFirst() : null;
        }
    }

    /** 调试开关开启时，向召唤者发送眼睛朝向与目标位置 */
    private void sendDebugFound() {
        if (this.owner == null || this.signalTarget == null
            || !Abadoned_greatworkServerConfig.getConfig().getDebugEyeLocating()) {
            return;
        }
        var player = this.level().getPlayerByUUID(this.owner);
        if (!(player instanceof ServerPlayer sp)) {
            return;
        }
        var target = Vec3.atCenterOf(this.signalTarget);
        var dir = target.subtract(this.position()).normalize();
        sp.sendSystemMessage(Component.literal(
            "[EyeOfLocating] target: " + this.targetId
                + " | position: (" + (int) target.x + ", " + (int) target.y + ", " + (int) target.z + ")"
                + " | direction: ("
                + String.format("%.2f", dir.x) + ", " + String.format("%.2f", dir.y) + ", " + String.format("%.2f", dir.z)
                + ")"));
    }

    // ==================== NBT ====================

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString(KEY_TARGET_ID, this.targetId);
        tag.putBoolean(KEY_IS_STRUCTURE, this.isStructure);
        tag.putBoolean(KEY_SEARCHING, this.isSearching());
        if (this.signalTarget != null) {
            tag.putInt(KEY_SIGNAL_X, this.signalTarget.getX());
            tag.putInt(KEY_SIGNAL_Y, this.signalTarget.getY());
            tag.putInt(KEY_SIGNAL_Z, this.signalTarget.getZ());
        }
        if (this.owner != null) {
            tag.putUUID(KEY_OWNER, this.owner);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.targetId = tag.getString(KEY_TARGET_ID);
        this.isStructure = tag.getBoolean(KEY_IS_STRUCTURE);
        boolean wasSearching = tag.getBoolean(KEY_SEARCHING);
        if (tag.contains(KEY_SIGNAL_X)) {
            this.signalTarget = new BlockPos(
                tag.getInt(KEY_SIGNAL_X), tag.getInt(KEY_SIGNAL_Y), tag.getInt(KEY_SIGNAL_Z));
            this.found = !this.targetId.isEmpty();
            this.setSearching(false);
            // 原版不保存 tx/ty/tz，重载后需要重新 signalTo 恢复飞行目标
            this.signalTo(this.signalTarget);
        } else if (wasSearching) {
            // 区块/存档重载后原异步任务已失效，置为探寻态并尽快碎裂清理
            this.found = false;
            this.setSearching(true);
            this.pendingFail = true;
        }
        if (tag.hasUUID(KEY_OWNER)) {
            this.owner = tag.getUUID(KEY_OWNER);
        }
    }
}

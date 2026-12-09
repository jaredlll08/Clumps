package com.blamejared.clumps.mixin;

import com.blamejared.clumps.ClumpsCommon;
import com.blamejared.clumps.api.ClumpsConstants;
import com.blamejared.clumps.api.events.IRepairEvent;
import com.blamejared.clumps.api.events.IValueEvent;
import com.blamejared.clumps.helper.IClumpedOrb;
import com.blamejared.clumps.platform.Services;
import com.mojang.datafixers.util.Either;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantedItemInUse;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@SuppressWarnings("OptionalUsedAsFieldOrParameterType")
@Mixin(value = ExperienceOrb.class, priority = 1001)
public abstract class MixinExperienceOrb extends Entity implements IClumpedOrb {
    
    @Shadow
    private int count;
    
    @Shadow
    private int age;
    
    @Shadow
    protected abstract int repairPlayerItems(ServerPlayer player, int amount);
    
    @Shadow
    private static boolean canMerge(ExperienceOrb orb, int id, int value) {
        
        return false;
    }
    
    @Shadow
    public abstract int getValue();
    
    @Shadow
    protected abstract void setValue(int value);
    
    @Unique
    public Map<Integer, Integer> clumps$clumpedMap;
    
    @Unique
    public Optional<EnchantedItemInUse> clumps$currentEntry;
    
    public MixinExperienceOrb(EntityType<?> entityType, Level level) {
        
        super(entityType, level);
    }
    
    @Inject(method = "canMerge(Lnet/minecraft/world/entity/ExperienceOrb;)Z", at = @At("HEAD"), cancellable = true)
    private void canMerge(ExperienceOrb orb, CallbackInfoReturnable<Boolean> cir) {
        
        cir.setReturnValue(orb.isAlive() && ((Object) this) != orb);
    }
    
    @Inject(method = "canMerge(Lnet/minecraft/world/entity/ExperienceOrb;II)Z", at = @At("HEAD"), cancellable = true)
    private static void canMerge(ExperienceOrb orb, int id, int value, CallbackInfoReturnable<Boolean> cir) {
        
        cir.setReturnValue(orb.isAlive());
    }
    
    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At(value = "HEAD"), cancellable = true)
    public void playerTouch(Player player, CallbackInfo ci) {
        
        if(player instanceof ServerPlayer serverPlayer) {
            // Fire the Forge event
            if(ClumpsCommon.pickupXPEvent.test(serverPlayer, (ExperienceOrb) (Entity) this)) {
                return;
            }
            serverPlayer.takeXpDelay = 0;
            serverPlayer.take(this, 1);
            
            if(this.getValue() != 0 || clumps$resolve()) {
                AtomicInteger toGive = new AtomicInteger();
                clumps$getClumpedMap().forEach((value, amount) -> {
                    Either<IValueEvent, Integer> result = Services.EVENT.fireValueEvent(serverPlayer, value);
                    int actualValue = result.map(IValueEvent::getValue, UnaryOperator.identity());
                    
                    for(int i = 0; i < amount; i++) {
                        int leftOver = Services.EVENT.fireRepairEvent(serverPlayer, actualValue)
                                .map(IRepairEvent::getValue, UnaryOperator.identity());
                        if(leftOver == actualValue) {
                            leftOver = this.repairPlayerItems(serverPlayer, actualValue);
                        }
                        if(leftOver > 0) {
                            toGive.addAndGet(leftOver);
                        }
                    }
                });
                if(toGive.get() > 0) {
                    serverPlayer.giveExperiencePoints(toGive.get());
                }
            }
            this.discard();
            ci.cancel();
        }
    }
    
    @ModifyVariable(method = "repairPlayerItems", at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getRandomItemWith(Lnet/minecraft/core/component/DataComponentType;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Predicate;)Ljava/util/Optional;"), name = "selected")
    public Optional<EnchantedItemInUse> clumps$captureCurrentEntry(Optional<EnchantedItemInUse> selected) {
        
        clumps$currentEntry = selected;
        return selected;
    }
    
    @Inject(method = "repairPlayerItems", cancellable = true, at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getRandomItemWith(Lnet/minecraft/core/component/DataComponentType;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Predicate;)Ljava/util/Optional;"))
    public void clumps$repairPlayerItems(ServerPlayer player, int amount, CallbackInfoReturnable<Integer> cir) {
        
        cir.setReturnValue(clumps$currentEntry.map(foundItem -> {
            ItemStack itemstack = foundItem.itemStack();
            int xpToRepair = EnchantmentHelper.modifyDurabilityToRepairFromXp(player.level(), itemstack, (int) (amount * Services.PLATFORM.getRepairRatio(itemstack)));
            int toRepair = Math.min(xpToRepair, itemstack.getDamageValue());
            itemstack.setDamageValue(itemstack.getDamageValue() - toRepair);
            if(toRepair > 0) {
                int used = amount - toRepair * amount / xpToRepair;
                if(used > 0) {
                    return this.repairPlayerItems(player, used);
                }
            }
            return 0;
        }).orElse(amount));
    }
    
    @Inject(method = "merge(Lnet/minecraft/world/entity/ExperienceOrb;)V", at = @At(value = "INVOKE", target = "net/minecraft/world/entity/ExperienceOrb.discard()V", shift = At.Shift.BEFORE), cancellable = true)
    public void merge(ExperienceOrb orb, CallbackInfo ci) {
        
        Map<Integer, Integer> otherMap = ((IClumpedOrb) orb).clumps$getClumpedMap();
        this.count = clumps$getClumpedMap().values().stream().reduce(Integer::sum).orElse(1);
        this.age = Math.min(this.age, ((ExperienceOrbAccess) orb).clumps$getAge());
        clumps$setClumpedMap(Stream.of(clumps$getClumpedMap(), otherMap)
                .flatMap(map -> map.entrySet().stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Integer::sum)));
        orb.discard();
        ci.cancel();
    }
    
    
    @Inject(method = "tryMergeToExisting(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;I)Z", at = @At(value = "HEAD"), cancellable = true)
    private static void tryMergeToExisting(ServerLevel level, Vec3 pos, int value, CallbackInfoReturnable<Boolean> cir) {
        
        AABB aABB = AABB.ofSize(pos, 1.0D, 1.0D, 1.0D);
        int id = level.getRandom().nextInt(40);
        List<ExperienceOrb> list = level.getEntities(EntityTypeTest.forClass(ExperienceOrb.class), aABB, (orbx) -> canMerge(orbx, id, value));
        if(!list.isEmpty()) {
            ExperienceOrb experienceOrb = list.getFirst();
            Map<Integer, Integer> clumpedMap = ((IClumpedOrb) experienceOrb).clumps$getClumpedMap();
            ((IClumpedOrb) experienceOrb).clumps$setClumpedMap(Stream.of(clumpedMap, Map.of(value, 1))
                    .flatMap(map -> map.entrySet().stream())
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Integer::sum)));
            ((ExperienceOrbAccess) experienceOrb).clumps$setCount(clumpedMap.values()
                    .stream()
                    .reduce(Integer::sum)
                    .orElse(1));
            ((ExperienceOrbAccess) experienceOrb).clumps$setAge(0);
            cir.setReturnValue(true);
        } else {
            cir.setReturnValue(false);
        }
    }
    
    
    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    public void addAdditionalSaveData(ValueOutput output, CallbackInfo ci) {
        
        output.storeNullable(ClumpsConstants.CLUMPS_STORED_VALUES_KEY, ClumpsConstants.CLUMPED_MAP_CODEC, clumps$clumpedMap);
    }
    
    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    public void readAdditionalSaveData(ValueInput input, CallbackInfo ci) {
        
        clumps$setClumpedMap(input.read(ClumpsConstants.CLUMPS_STORED_VALUES_KEY, ClumpsConstants.CLUMPED_MAP_CODEC)
                .or(() -> input.read(ClumpsConstants.LEGACY_CLUMPS_STORED_VALUES_KEY, CompoundTag.CODEC)
                        .map(compoundTag -> {
                            Map<Integer, Integer> map = new HashMap<>();
                            for(String s : compoundTag.keySet()) {
                                compoundTag.getInt(s).ifPresent(value -> map.put(Integer.parseInt(s), value));
                            }
                            return map;
                        }))
                .orElseGet(() -> Map.of(getValue(), count)));
    }
    
    
    @Override
    public Map<Integer, Integer> clumps$getClumpedMap() {
        
        if(clumps$clumpedMap == null) {
            clumps$clumpedMap = new HashMap<>();
            clumps$clumpedMap.put(getValue(), 1);
        }
        return clumps$clumpedMap;
    }
    
    @Override
    public void clumps$setClumpedMap(Map<Integer, Integer> map) {
        
        clumps$clumpedMap = map;
        clumps$resolve();
    }
    
    @Override
    public boolean clumps$resolve() {
        
        setValue(clumps$getClumpedMap().entrySet()
                .stream()
                .map(entry -> entry.getKey() * entry.getValue())
                .reduce(Integer::sum)
                .orElse(1));
        return getValue() > 0;
    }
    
}

package org.purpurmc.purpur.entity;

import com.mojang.logging.LogUtils;
import io.papermc.paper.adventure.PaperAdventure;
import net.kyori.adventure.text.Component;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import org.bukkit.block.EntityBlockStorage;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataTypeRegistry;
import org.bukkit.craftbukkit.CraftRegistry;
import org.bukkit.entity.Bee;
import org.bukkit.entity.EntityType;
import org.bukkit.persistence.PersistentDataContainer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import java.util.Locale;

public class PurpurStoredBee implements StoredEntity<Bee> {
    static final Logger LOGGER = LogUtils.getLogger();

    private static final CraftPersistentDataTypeRegistry DATA_TYPE_REGISTRY = new CraftPersistentDataTypeRegistry();

    private final EntityBlockStorage<Bee> blockStorage;
    private final BeehiveBlockEntity snapshot;
    private BeehiveBlockEntity.BeeData handle;
    private final CraftPersistentDataContainer persistentDataContainer = new CraftPersistentDataContainer(PurpurStoredBee.DATA_TYPE_REGISTRY);

    private Component customName;

    public PurpurStoredBee(BeehiveBlockEntity.BeeData data, EntityBlockStorage<Bee> blockStorage, final BeehiveBlockEntity blockEntity) {
        this.snapshot = blockEntity;
        this.handle = data;
        this.blockStorage = blockStorage;

        CompoundTag customData = data.occupant.entityData().copyTagWithoutId();

        try (ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(blockEntity.problemPath(), LOGGER)) {
            ValueInput valueInput = TagValueInput.create(scopedCollector, CraftRegistry.getMinecraftRegistry(), customData);

            net.minecraft.network.chat.Component customNameMinecraft = BlockEntity.parseCustomNameSafe(valueInput, "CustomName");
            this.customName = customNameMinecraft == null ? null : PaperAdventure.asAdventure(customNameMinecraft);

            if (customData.get("BukkitValues") instanceof CompoundTag compoundTag) {
                this.persistentDataContainer.putAll(compoundTag);
            }
        }
    }

    public BeehiveBlockEntity.BeeData getHandle() {
        return handle;
    }

    @Override
    public @Nullable Component customName() {
        return customName;
    }

    @Override
    public void customName(@Nullable Component customName) {
        this.customName = customName;
    }

    @Override
    public @Nullable String getCustomName() {
        return customName == null ? null : PaperAdventure.asPlain(customName, Locale.US);
    }

    @Override
    public void setCustomName(@Nullable String name) {
        customName(name != null ? Component.text(name) : null);
    }

    @Override
    public @NotNull PersistentDataContainer getPersistentDataContainer() {
        return persistentDataContainer;
    }

    @Override
    public boolean hasBeenReleased() {
        return !blockStorage.getEntities().contains(this);
    }

    @Override
    public @Nullable Bee release() {
        return blockStorage.releaseEntity(this);
    }

    @Override
    public @Nullable EntityBlockStorage<Bee> getBlockStorage() {
        if(hasBeenReleased()) {
            return null;
        }

        return blockStorage;
    }

    @Override
    public @NotNull EntityType getType() {
        return EntityType.BEE;
    }

    @Override
    public void update() {
        var occupants = this.snapshot.getStored();
        int index = occupants.indexOf(this.handle);
        if (index < 0) {
            return;
        }

        var original = this.handle.occupant.entityData();
        CompoundTag data = original.copyTagWithoutId();
        if (this.persistentDataContainer.isEmpty()) {
            data.remove("BukkitValues");
        } else {
            data.put("BukkitValues", this.persistentDataContainer.toTagCompound().copy());
        }
        if (this.customName == null) {
            data.remove("CustomName");
        } else {
            data.store("CustomName", ComponentSerialization.CODEC, CraftRegistry.getMinecraftRegistry().createSerializationContext(NbtOps.INSTANCE),
                PaperAdventure.asVanilla(this.customName));
        }

        BeehiveBlockEntity.BeeData updated = this.handle.withEntityData(TypedEntityData.of(original.type(), data));
        occupants.set(index, updated);
        this.handle = updated;
    }
}

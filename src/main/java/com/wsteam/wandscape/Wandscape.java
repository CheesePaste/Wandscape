package com.wsteam.wandscape;
import com.wsteam.wandscape.api.NpcMainHandApi;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.building.BuildingNoSpawnZoneHandler;
import com.wsteam.wandscape.content.building.ChunkLoadManager;
import com.wsteam.wandscape.content.building.internal.*;
import com.wsteam.wandscape.content.building.network.*;
import com.wsteam.wandscape.content.building.projection.network.*;
import com.wsteam.wandscape.content.building.scanner.CreativeScannerBlock;
import com.wsteam.wandscape.content.building.scanner.CreativeScannerBlockEntity;
import com.wsteam.wandscape.content.building.scanner.InteractSpotMarkerBlock;
import com.wsteam.wandscape.content.building.scanner.ScannerBlock;
import com.wsteam.wandscape.content.building.scanner.ScannerBlockEntity;
import com.wsteam.wandscape.content.building.scanner.ScannerExportDirs;
import com.wsteam.wandscape.content.colony.ColonyApiImpl;
import com.wsteam.wandscape.content.colony.ColonyLevelData;
import com.wsteam.wandscape.content.colony.ColonyLevelManager;
import com.wsteam.wandscape.content.colony.exploration.ExplorationRegionGenerator;
import com.wsteam.wandscape.content.colony.exploration.ExplorationRegionLoader;
import com.wsteam.wandscape.content.colony.exploration.ExplorationRewardService;
import com.wsteam.wandscape.content.colony.raid.ColonyRaidTracker;
import com.wsteam.wandscape.content.colony.raid.RaidTriggerScanner;
import com.wsteam.wandscape.content.colony.service.ColonyStatusService;
import com.wsteam.wandscape.content.colony.sound.ColonyAmbientTracker;
import com.wsteam.wandscape.content.colony.stats.internal.StatisticsCollector;
import com.wsteam.wandscape.content.command.*;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.element.internal.ElementApiImpl;
import com.wsteam.wandscape.content.element.internal.ElementMappingLoader;
import com.wsteam.wandscape.content.items.compass.CompassSyncHandler;
import com.wsteam.wandscape.content.items.compass.CompassTier;
import com.wsteam.wandscape.content.items.compass.MagicCompassItem;
import com.wsteam.wandscape.content.items.element.ElementItem;
import com.wsteam.wandscape.content.items.guidebook.item.GuideBookItem;
import com.wsteam.wandscape.content.items.magic.SpellItem;
import com.wsteam.wandscape.content.items.magic.wand.internal.WandApiImpl;
import com.wsteam.wandscape.content.items.magic.wand.internal.WandPresetLoader.WandPreset;
import com.wsteam.wandscape.content.items.magic.wand.internal.WandPresetLoader;
import com.wsteam.wandscape.content.items.magic.wand.item.WandItem;
import com.wsteam.wandscape.content.items.oathring.OathRingItem;
import com.wsteam.wandscape.content.items.oathring.RingTier;
import com.wsteam.wandscape.content.items.oathring.internal.OathRingSavedData;
import com.wsteam.wandscape.content.items.oathring.internal.OathRingSyncHandler;
import com.wsteam.wandscape.content.items.scepter.OmniScepterItem;
import com.wsteam.wandscape.content.items.scepter.ScepterItem;
import com.wsteam.wandscape.content.items.scepter.ScepterKind;
import com.wsteam.wandscape.content.items.scepter.internal.ScepterApiImpl;
import com.wsteam.wandscape.content.items.scepter.internal.ScepterDeathHandler;
import com.wsteam.wandscape.content.items.scepter.internal.ScepterInteractHandler;
import com.wsteam.wandscape.content.items.scepter.internal.ScepterMarksSavedData;
import com.wsteam.wandscape.content.magic.data.MagicDef;
import com.wsteam.wandscape.content.magic.entity.MagicBeamEntity;
import com.wsteam.wandscape.content.magic.internal.MagicCastManager;
import com.wsteam.wandscape.content.magic.internal.MagicCircleLoader;
import com.wsteam.wandscape.content.magic.internal.SpellbookLoader;
import com.wsteam.wandscape.content.magic.internal.SpellcastingApiImpl;
import com.wsteam.wandscape.content.magic.internal.WandscapeEffects;
import com.wsteam.wandscape.content.magic.worldresponse.SolidFluidBlock;
import com.wsteam.wandscape.content.npc.HostileTargetingHandler;
import com.wsteam.wandscape.content.npc.NpcInventoryMenu;
import com.wsteam.wandscape.content.npc.NpcMenu;
import com.wsteam.wandscape.content.npc.NpcStrategyMenu;
import com.wsteam.wandscape.content.npc.entity.EvilMage;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.content.npc.guard.*;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.content.npc.internal.FriendlyForceApiImpl;
import com.wsteam.wandscape.content.npc.internal.NpcApiImpl;
import com.wsteam.wandscape.content.npc.internal.NpcAttributesApiImpl;
import com.wsteam.wandscape.content.npc.internal.NpcMainHandApiImpl;
import com.wsteam.wandscape.content.production.DefaultRecipeUnlocks;
import com.wsteam.wandscape.content.production.ProductionEligibility;
import com.wsteam.wandscape.content.production.ProductionRecipeLoader;
import com.wsteam.wandscape.content.production.ProductionRecipeManager;
import com.wsteam.wandscape.content.road.data.RoadPresetLoader;
import com.wsteam.wandscape.content.road.engine.RoadApiImpl;
import com.wsteam.wandscape.content.road.engine.RoadSavedData;
import com.wsteam.wandscape.content.road.engine.RoadSegmentListener;
import com.wsteam.wandscape.content.task.TaskPoolSavedData;
import com.wsteam.wandscape.content.task.boundary.WandscapeBlockInteractExecutor;
import com.wsteam.wandscape.content.tourist.entity.TouristEntity;
import com.wsteam.wandscape.content.tourist.internal.*;
import com.wsteam.wandscape.content.warehouse.WarehouseManager;
import com.wsteam.wandscape.content.warehouse.WarehouseMenu;
import com.wsteam.wandscape.content.warehouse.WarehouseTerminalItem;
import com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.util.ItemData;
import com.wsteam.wandscape.foundation.networking.Net;
import com.wsteam.wandscape.foundation.networking.PayloadRegistry;
import com.wsteam.wandscape.foundation.registry.WandscapeSounds;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.DatapackDataSyncChunkPacket;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.WandscapeBalanceLoader;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.WandscapeDataLoader;
import com.wsteam.wandscape.impl.EngineBootstrap;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.minecraft.world.item.SpawnEggItem;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

// engine wildcard replaced


@Mod(Wandscape.MODID)
public class Wandscape {
    public static final String MODID = "wandscape";
    private static final String TAG = "Wandscape";

    // ---- DeferredRegisters ----
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, MODID);
    public static final DeferredHolder<EntityType<?>, EntityType<TransportItemEntity>> TRANSPORT_ITEM =
            ENTITIES.register("transport_item", registryId ->
                    EntityType.Builder.<TransportItemEntity>of(TransportItemEntity::new, MobCategory.MISC)
                            .sized(0.25f, 0.25f)
                            .clientTrackingRange(10)
                            .updateInterval(20)
                            .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, registryId)));
    public static final DeferredRegister<ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, MODID);
    public static final DeferredRegister<net.minecraft.world.effect.MobEffect> MOB_EFFECTS =
            DeferredRegister.create(Registries.MOB_EFFECT, MODID);
    /** 自定义 EntityDataSerializer 必须注册到 ENTITY_DATA_SERIALIZERS（NeoForge 限制 vanilla 表），否则 SynchedEntityData 取不到 ID。 */
    public static final DeferredRegister<EntityDataSerializer<?>> ENTITY_DATA_SERIALIZERS =
            DeferredRegister.create(NeoForgeRegistries.ENTITY_DATA_SERIALIZERS, MODID);
    /** 光束终点序列化器（Optional<Vec3>），供 MagicBeamEntity 同步身体中心/方块命中点。 */
    public static final DeferredHolder<EntityDataSerializer<?>, EntityDataSerializer<?>> BEAM_TARGET_SERIALIZER =
            ENTITY_DATA_SERIALIZERS.register("beam_target", () -> MagicBeamEntity.OPTIONAL_VEC3);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, MODID);
    /** 仓库容器菜单（玩家槽 vanilla + 仓库只读槽，见 warehouse/WarehouseMenu）。 */
    public static final DeferredHolder<MenuType<?>, MenuType<WarehouseMenu>> WAREHOUSE_MENU =
            MENUS.register("warehouse", () ->
                    new MenuType<>(WarehouseMenu::new, FeatureFlags.DEFAULT_FLAGS));
    /** NPC 装备容器菜单（4 盔甲 + 1 法杖 + 玩家槽，见 npc/NpcMenu）。 */
    public static final DeferredHolder<MenuType<?>, MenuType<NpcMenu>> NPC_MENU =
            MENUS.register("npc", () ->
                    new MenuType<>(NpcMenu::new, FeatureFlags.DEFAULT_FLAGS));
    /** NPC 施法策略容器菜单（12 卷轴槽 + 玩家槽，见 npc/NpcStrategyMenu）。 */
    public static final DeferredHolder<MenuType<?>, MenuType<NpcStrategyMenu>> NPC_STRATEGY_MENU =
            MENUS.register("npc_strategy", () ->
                    new MenuType<>(NpcStrategyMenu::new, FeatureFlags.DEFAULT_FLAGS));
    /** NPC 背包容器菜单（27 格法师背包 + 玩家槽，见 npc/NpcInventoryMenu）。 */
    public static final DeferredHolder<MenuType<?>, MenuType<NpcInventoryMenu>> NPC_INVENTORY_MENU =
            MENUS.register("npc_inventory", () ->
                    IMenuTypeExtension.create(NpcInventoryMenu::new));

    // ---- Data loader ----
    public static final WandscapeDataLoader DATA_LOADER = new WandscapeDataLoader();
    /** 加载 data/wandscape/wandscape_balance.json，把可调平衡值灌进 BalanceValues（reload 时确定性重载）。 */
    public static final WandscapeBalanceLoader BALANCE_LOADER = new WandscapeBalanceLoader();
    /** 加载 data/<命名空间>/exploration_regions/*.json（数据包声明层，本模组不自带任何文件），野外宝箱地域配置。 */
    public static final ExplorationRegionLoader EXPLORATION_REGION_LOADER = new ExplorationRegionLoader(DATA_LOADER);

    // ---- 02 wand-system ----
    public static final DeferredItem<Item> WAND = ITEMS.register("wand",
            registryId -> new WandItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1)));
    public static final WandPresetLoader WAND_PRESET_LOADER = new WandPresetLoader(DATA_LOADER);
    public static final WandApiImpl WAND_API = new WandApiImpl();

    // ---- 指南书（右键打开教程首页） ----
    public static final DeferredItem<Item> GUIDE_BOOK = ITEMS.register("guide_book",
            registryId -> new GuideBookItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId))));
    /** 魔法物品（通用件，CUSTOM_DATA 存 magicId，见 magic/item/SpellItem.java）。 */
    public static final DeferredItem<Item> SPELL_SCROLL = ITEMS.register("spell_scroll",
            registryId -> new SpellItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1)));

    // ---- 03 element-system ----
    public static final ElementMappingLoader ELEMENT_MAPPING_LOADER = new ElementMappingLoader(DATA_LOADER);
    public static final ElementApiImpl ELEMENT_API = new ElementApiImpl(ELEMENT_MAPPING_LOADER);

    // 元素物品（代表一种元素，供 JEI/配方展示；获得后自动存入所在小镇仓库）
    public static final Map<ElementType, DeferredItem<Item>> ELEMENT_ITEMS = createElementItems();
    private static Map<ElementType, DeferredItem<Item>> createElementItems() {
        EnumMap<ElementType, DeferredItem<Item>> map = new EnumMap<>(ElementType.class);
        for (ElementType type : ElementType.values()) {
            map.put(type, ITEMS.register("element_" + type.getId(),
                    registryId -> new ElementItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1), type)));
        }
        return map;
    }

    // ---- magic: magic circle loader (magic_circles 类目) ----
    public static final MagicCircleLoader MAGIC_CIRCLE_LOADER = new MagicCircleLoader(DATA_LOADER);
    // ---- magic: spellbook loader (magic_spells 类目) ----
    public static final SpellbookLoader SPELLBOOK_LOADER = new SpellbookLoader(DATA_LOADER);
    // ---- magic: 施法决策 API（P3 玩家策略 + 条件） ----
    public static final SpellcastingApiImpl SPELLCASTING_API = new SpellcastingApiImpl();

    static {
        WandscapeApis.setMagicApi(SPELLCASTING_API);
        WandscapeApis.setProductionApi(new com.wsteam.wandscape.content.production.internal.ProductionApiImpl());
    }

    // ---- 10 production-stations: loader ----
    public static ProductionRecipeLoader PRODUCTION_RECIPE_LOADER;
    /** 加载 data/<命名空间>/default_recipes.json：开局即解锁的基础配方清单（不写进殖民地存档）。 */
    public static final DefaultRecipeUnlocks DEFAULT_RECIPE_UNLOCKS = new DefaultRecipeUnlocks();

    // ---- 07 npc-system: entity ----
    public static final DeferredHolder<EntityType<?>, EntityType<WandscapeNpc>> WANDSCAPE_NPC =
            ENTITIES.register("wandscape_npc", registryId ->
                    EntityType.Builder.of(WandscapeNpc::new, MobCategory.CREATURE)
                            .sized(0.6f, 1.8f)
                            .clientTrackingRange(10)
                            .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, registryId)));

    // ---- 敌对测试法师：与 NPC 法师同外观/属性/施法管线，索敌生存玩家 ----
    public static final DeferredHolder<EntityType<?>, EntityType<EvilMage>> EVIL_MAGE =
            ENTITIES.register("evil_mage", registryId ->
                    EntityType.Builder.of(EvilMage::new, MobCategory.MONSTER)
                            .sized(0.6f, 1.8f)
                            .clientTrackingRange(10)
                            .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, registryId)));

    // ---- 07 npc-system: particles ----
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> CAST_BOLT =
            PARTICLE_TYPES.register("cast_bolt", () -> new SimpleParticleType(false));

    // ---- magic: 法阵可染色点粒子 + 信标光束实体 ----
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> MAGIC_GLOW =
            PARTICLE_TYPES.register("magic_glow", () -> new SimpleParticleType(false));
    public static final DeferredHolder<EntityType<?>, EntityType<MagicBeamEntity>> MAGIC_BEAM =
            ENTITIES.register("magic_beam", registryId ->
                    EntityType.Builder.<MagicBeamEntity>of(MagicBeamEntity::new, MobCategory.MISC)
                            .sized(0.1f, 0.1f)
                            .clientTrackingRange(16)
                            .updateInterval(2)
                            .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, registryId)));

    // ---- 07 npc-system: spawn egg ----
    public static final DeferredItem<Item> WANDSCAPE_NPC_EGG =
            ITEMS.register("wandscape_npc_spawn_egg", registryId ->
                    new SpawnEggItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).spawnEgg(WANDSCAPE_NPC.get())));

    // ---- 敌对测试法师 spawn egg（深红/黑） ----
    public static final DeferredItem<Item> EVIL_MAGE_SPAWN_EGG =
            ITEMS.register("evil_mage_spawn_egg", registryId ->
                    new SpawnEggItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).spawnEgg(EVIL_MAGE.get())));

    // ---- tourist-system: entity ----
    public static final DeferredHolder<EntityType<?>, EntityType<TouristEntity>> TOURIST =
            ENTITIES.register("tourist", registryId ->
                    EntityType.Builder.of(TouristEntity::new, MobCategory.CREATURE)
                            // 1.95 比玩家(1.8)高，2 格高通道净空不足时游客会卡住；降到玩家身高即与玩家同通行能力
                            .sized(0.6f, 1.8f)
                            .clientTrackingRange(10)
                            .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, registryId)));

    // ---- tourist-system: spawn egg ----
    public static final DeferredItem<Item> TOURIST_SPAWN_EGG =
            ITEMS.register("tourist_spawn_egg", registryId ->
                    new SpawnEggItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).spawnEgg(TOURIST.get())));

    // ---- ring: 盟誓戒指（同玩家共享固定槽存储，见 ring/internal/）----
    public static final DeferredItem<Item> OATH_RING =
            ITEMS.register("oath_ring", registryId ->
                    new OathRingItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            RingTier.LOW));
    public static final DeferredItem<Item> OATH_RING_MID =
            ITEMS.register("oath_ring_mid", registryId ->
                    new OathRingItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            RingTier.MID));
    public static final DeferredItem<Item> OATH_RING_HIGH =
            ITEMS.register("oath_ring_high", registryId ->
                    new OathRingItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            RingTier.HIGH));

    // ---- scepter: 玩家权杖（和平/跟随/庇护/敌对）----
    // 已隐藏：配方 JSON 已从 data/wandscape/craft_recipes 删除、创造栏不再发放，玩家无法获得。
    // 注册与全部实现保留（庇护/敌对现由法杖的 WandModeService 复用，见 ScepterService），
    // 将来要重新放出只补回数据文件与本列表的 accept 即可。旧存档里的权杖仍能正常加载使用。
    public static final DeferredItem<Item> PEACE_WAND =
            ITEMS.register("peace_wand", registryId ->
                    new ScepterItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            ScepterKind.PEACE));
    public static final DeferredItem<Item> FOLLOW_WAND =
            ITEMS.register("follow_wand", registryId ->
                    new ScepterItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            ScepterKind.FOLLOW));
    public static final DeferredItem<Item> SHELTER_WAND =
            ITEMS.register("shelter_wand", registryId ->
                    new ScepterItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            ScepterKind.SHELTER));
    public static final DeferredItem<Item> HOSTILE_WAND =
            ITEMS.register("hostile_wand", registryId ->
                    new ScepterItem(
                            new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1),
                            ScepterKind.HOSTILE));
    public static final DeferredItem<Item> OMNI_SCEPTER =
            ITEMS.register("omni_scepter", registryId ->
                    new OmniScepterItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1)));
    public static final ScepterApiImpl SCEPTER_API =
            new ScepterApiImpl();

    // ---- compass: 魔法指南针（三档，指针指向玩家自己殖民地的市政厅，装备工坊 1/10/20 级配方产出）----
    public static final DeferredItem<Item> MAGIC_COMPASS =
            ITEMS.register("magic_compass", registryId ->
                    new MagicCompassItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1), CompassTier.BASIC));
    public static final DeferredItem<Item> ADVANCED_MAGIC_COMPASS =
            ITEMS.register("advanced_magic_compass", registryId ->
                    new MagicCompassItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1), CompassTier.ADVANCED));
    public static final DeferredItem<Item> ULTIMATE_MAGIC_COMPASS =
            ITEMS.register("ultimate_magic_compass", registryId ->
                    new MagicCompassItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1), CompassTier.ULTIMATE));

    // ---- warehouse terminal: 仓库终端（右键打开本殖民地仓库面板，装备工坊 20 级配方产出；Curios 手饰槽待办）----
    public static final DeferredItem<Item> WAREHOUSE_TERMINAL =
            ITEMS.register("warehouse_terminal", registryId ->
                    new WarehouseTerminalItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1)));

    // ---- soulward charm: 守魂护符（法师饰品，Curios charm 槽；死亡不掉落并在复活时全额归还）----
    public static final DeferredItem<Item> SOULWARD_CHARM =
            ITEMS.register("soulward_charm", registryId ->
                    new com.wsteam.wandscape.content.items.charm.SoulwardCharmItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(1)));

    // ---- blueprint: 物品图纸（开启宝箱/游客满满意度离场 5% 概率产出，右键打开配方面板自选解锁任意配方）----
    public static final DeferredItem<Item> ITEM_BLUEPRINT =
            ITEMS.register("item_blueprint", registryId ->
                    new com.wsteam.wandscape.content.production.BlueprintItem(new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId)).stacksTo(64)));

    // ---- building-scanner blocks ----
    // Creative Building Scanner (full-featured, for creators) — renamed from building_scanner to
    // creative_building_scanner; the plain id "building_scanner" now belongs to the Survival scanner.
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.createBlocks(MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);

    public static final DeferredHolder<Block, Block> CREATIVE_BUILDING_SCANNER = BLOCKS.register("creative_building_scanner",
            registryId -> new CreativeScannerBlock(BlockBehaviour.Properties.of().setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, registryId)).strength(2.0f).noOcclusion(),
                    Wandscape.CREATIVE_BUILDING_SCANNER_BE::get));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CreativeScannerBlockEntity>> CREATIVE_BUILDING_SCANNER_BE =
            BLOCK_ENTITY_TYPES.register("creative_building_scanner",
                    () -> new BlockEntityType<>(
                            CreativeScannerBlockEntity::new,
                            CREATIVE_BUILDING_SCANNER.get()));

    public static final DeferredItem<Item> CREATIVE_BUILDING_SCANNER_ITEM =
            ITEMS.register("creative_building_scanner", registryId -> new BlockItem(CREATIVE_BUILDING_SCANNER.get(), new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId))));

    public static final DeferredHolder<Block, Block> BUILDING_SCANNER = BLOCKS.register("building_scanner",
            registryId -> new ScannerBlock(BlockBehaviour.Properties.of().setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, registryId)).strength(2.0f).noOcclusion(),
                    Wandscape.BUILDING_SCANNER_BE::get));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ScannerBlockEntity>> BUILDING_SCANNER_BE =
            BLOCK_ENTITY_TYPES.register("building_scanner",
                    () -> new BlockEntityType<>(
                            ScannerBlockEntity::new,
                            BUILDING_SCANNER.get()));

    public static final DeferredItem<Item> BUILDING_SCANNER_ITEM =
            ITEMS.register("building_scanner", registryId -> new BlockItem(BUILDING_SCANNER.get(), new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId))));

    public static final DeferredHolder<Block, Block> INTERACT_SPOT_MARKER = BLOCKS.register("interact_spot_marker",
            registryId -> new InteractSpotMarkerBlock(
                    BlockBehaviour.Properties.of().setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, registryId)).strength(2.0f).noOcclusion()));
    public static final DeferredItem<Item> INTERACT_SPOT_MARKER_ITEM =
            ITEMS.register("interact_spot_marker", registryId -> new BlockItem(INTERACT_SPOT_MARKER.get(), new Item.Properties().setId(net.minecraft.resources.ResourceKey.create(Registries.ITEM, registryId))));

    // ---- 《世界应答》移山填海的液面替身 ----
    // 外表与原版液面齐平、但有支撑（见 SolidFluidBlock）。**故意不注册物品、不进创造栏**：
    // 它只该由 TerraformEffect 在人踩上液面前临时放下，走开/停止就换回真液体。
    public static final DeferredHolder<Block, Block> WORLD_RESPONSE_WATER = BLOCKS.register("world_response_water",
            registryId -> new SolidFluidBlock(Fluids.WATER, liquidCloneProperties(false).setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, registryId))));
    public static final DeferredHolder<Block, Block> WORLD_RESPONSE_LAVA = BLOCKS.register("world_response_lava",
            registryId -> new SolidFluidBlock(Fluids.LAVA, liquidCloneProperties(true).setId(net.minecraft.resources.ResourceKey.create(Registries.BLOCK, registryId))));

    /**
     * 液面替身的共同属性：不可破坏（玩家/爆炸都动不了，回滚才只需管我们自己）、不掉落、
     * 不挡光不遮视线不窒息（免得站在上面被闷到）、没有脚步声、活塞推不动。
     *
     * @param emissive 岩浆替身要自带 15 级光，否则夜里那格岩浆会明显变暗
     */
    private static BlockBehaviour.Properties liquidCloneProperties(boolean emissive) {
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
                .strength(-1.0F, 3600000.8F)
                .mapColor(MapColor.NONE)
                .noLootTable()
                .noOcclusion()
                .isValidSpawn((state, level, pos, type) -> false)
                .isViewBlocking((state, level, pos) -> false)
                .isSuffocating((state, level, pos) -> false)
                .noTerrainParticles()
                .sound(SoundType.EMPTY)
                .pushReaction(PushReaction.BLOCK);
        return emissive ? properties.lightLevel(state -> 15) : properties;
    }

    // ---- Creative tab ----
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> WANDSCAPE_TAB =
            CREATIVE_MODE_TABS.register("wandscape_tab", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.wandscape"))
                    .icon(() -> new ItemStack(WAND.get()))
                    .displayItems((params, output) -> {
                        output.accept(WAND.get());
                        acceptWandPresets(output);
                        output.accept(WANDSCAPE_NPC_EGG.get());
                        output.accept(EVIL_MAGE_SPAWN_EGG.get());
                        output.accept(TOURIST_SPAWN_EGG.get());
                        output.accept(OATH_RING.get());
                        output.accept(OATH_RING_MID.get());
                        output.accept(OATH_RING_HIGH.get());
                        // 权杖（PEACE/FOLLOW/SHELTER/HOSTILE/OMNI_SCEPTER）不在此列：物品与代码保留待复用，
                        // 但从装备工坊配方与创造栏双双撤下（见 scepter/），玩家手里只留法杖这一件指挥道具。
                        output.accept(MAGIC_COMPASS.get());
                        output.accept(ADVANCED_MAGIC_COMPASS.get());
                        output.accept(ULTIMATE_MAGIC_COMPASS.get());
                        output.accept(WAREHOUSE_TERMINAL.get());
                        output.accept(SOULWARD_CHARM.get());
                        output.accept(CREATIVE_BUILDING_SCANNER_ITEM.get());
                        output.accept(BUILDING_SCANNER_ITEM.get());
                        output.accept(INTERACT_SPOT_MARKER_ITEM.get());
                        output.accept(GUIDE_BOOK.get());
                        output.accept(SPELL_SCROLL.get());
                        output.accept(ITEM_BLUEPRINT.get());
                        acceptBoundSpellScrolls(output);
                        ELEMENT_ITEMS.values().forEach(item -> output.accept(item.get()));
                    })
                    .build());

    /** 创造栏补发各法杖预设变体（数据驱动：新法杖配方自动出现）。 */
    private static void acceptWandPresets(CreativeModeTab.Output output) {
        for (WandPreset preset : WAND_PRESET_LOADER.getAllPresets().values()) {
            ItemStack stack = new ItemStack(WAND.get());
            ItemData.setTag(stack, preset.nbt());
            output.accept(stack);
        }
    }

    /** 创造栏补发各战斗/特殊魔法的已绑定卷轴（数据驱动：新魔法自动出现；ALTAR 祭坛专属不物品化）。 */
    private static void acceptBoundSpellScrolls(CreativeModeTab.Output output) {
        for (MagicDef def : SpellbookLoader.getAllSpecs().values()) {
            if (def.category() == MagicDef.Category.ALTAR) continue;
            ItemStack stack = new ItemStack(SPELL_SCROLL.get());
            SpellItem.setMagicId(stack, def.id());
            output.accept(stack);
        }
    }

    // ---- API instances ----
    private final BuildingApiImpl buildingApi = new BuildingApiImpl();
    private final BuildingConfigLoader configLoader = BuildingConfigLoader.getInstance();
    public static final RoadPresetLoader ROAD_PRESET_LOADER =
            RoadPresetLoader.getInstance();
    private final DecorationBonusSystem decorationBonusSystem;
    private final ShopStockManager shopStockManager;
    private final TavernApiImpl tavernApi;
    /** 外部模组登记殖民地工人的 API 实现；每 tick 对账清理被外部移除的工作者。 */
    private final com.wsteam.wandscape.content.npc.internal.ColonyWorkerApiImpl colonyWorkerApi;

    public Wandscape(IEventBus modEventBus, ModContainer modContainer) {
        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(this::onEntityAttributeCreation);
        modEventBus.addListener(this::onRegisterPayloads);

        ITEMS.register(modEventBus);
        ENTITIES.register(modEventBus);
        PARTICLE_TYPES.register(modEventBus);
        CREATIVE_MODE_TABS.register(modEventBus);
        BLOCKS.register(modEventBus);
        BLOCK_ENTITY_TYPES.register(modEventBus);
        MOB_EFFECTS.register(modEventBus);
        ENTITY_DATA_SERIALIZERS.register(modEventBus);
        MENUS.register(modEventBus);
        WandscapeSounds.SOUNDS.register(modEventBus);
        com.wsteam.wandscape.content.npc.WandscapeAttributes.ATTRIBUTES.register(modEventBus);
        WandscapeEffects.PETRIFICATION.getId();

        NeoForge.EVENT_BUS.register(this);
        NeoForge.EVENT_BUS.register(HostileTargetingHandler.class);
        NeoForge.EVENT_BUS.register(BuildingNoSpawnZoneHandler.class);
        NeoForge.EVENT_BUS.register(OathRingSyncHandler.class);
        NeoForge.EVENT_BUS.register(CompassSyncHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.foundation.ui.settings.ConfigSyncHandler.class);
        NeoForge.EVENT_BUS.register(ScepterInteractHandler.class);
        NeoForge.EVENT_BUS.register(ScepterDeathHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.items.magic.wand.internal.WandInteractHandler.class);
        NeoForge.EVENT_BUS.register(SelfDefenseHandler.class);
        NeoForge.EVENT_BUS.register(FollowAttackHandler.class);
        NeoForge.EVENT_BUS.register(NpcSpellPowerHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.npc.guard.NpcFriendlyFireHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.npc.guard.FriendlyTargetingHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.npc.internal.NpcDeathHandler.class);
        NeoForge.EVENT_BUS.register(BuildingInteractHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.colony.guard.ColonyLandProtectionHandler.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.foundation.ui.panel.PanelStateTracker.class);
        NeoForge.EVENT_BUS.register(com.wsteam.wandscape.content.task.network.TaskPanelSyncTracker.class);
        DailySettlementSystem.register();
        StatisticsCollector.register();
        decorationBonusSystem = DecorationBonusSystem.register();
        shopStockManager = ShopStockManager.register();
        WonderEffectApplier.register();
        BuildingInteractHandler.setShopStockManager(shopStockManager);
        TouristSpawnSystem.register();
        HotelStayHandler.register();
        MarkerPreviewManager.register();
        com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCompat.init(modEventBus);
        com.wsteam.wandscape.compat.goety.GoetyCompat.init(modEventBus);
        com.wsteam.wandscape.compat.curios.CuriosCompat.init(modEventBus);
        com.wsteam.wandscape.compat.patchouli.PatchouliCompat.init(modEventBus);
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        modContainer.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);

        // Keep log verbosity in sync with the config (applies on load and reload)
        modEventBus.addListener(this::onModConfig);

        // Register API implementations
        WandscapeApis.setBuildingApi(buildingApi);
        WandscapeApis.setNpcApi(new NpcApiImpl());
        WandscapeApis.setNpcAttributesApi(new NpcAttributesApiImpl());
        WandscapeApis.setScepterApi(SCEPTER_API);
        WandscapeApis.setWarehouseApi(new WarehouseManager());
        WandscapeApis.setMageHutApi(new com.wsteam.wandscape.content.building.internal.MageHutApiImpl());
        WandscapeApis.setColonyApi(ColonyApiImpl.get());
        WandscapeApis.setFriendlyForceApi(new FriendlyForceApiImpl());
        // 殖民地工作者登记：其它模组把自己的生物变成殖民地工人（走同一条工作链）
        colonyWorkerApi = new com.wsteam.wandscape.content.npc.internal.ColonyWorkerApiImpl();
        WandscapeApis.setColonyWorkerApi(colonyWorkerApi);
        // 法师主手（法杖）槽准入：先装 API，再让 compat 层按模组加载态预注册铁魔法/诡厄法杖标签判定
        NpcMainHandApi mainHandApi = new NpcMainHandApiImpl();
        WandscapeApis.setNpcMainHandApi(mainHandApi);
        com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCompat.registerAllowedMainHandItems(mainHandApi);
        com.wsteam.wandscape.compat.goety.GoetyCompat.registerAllowedMainHandItems(mainHandApi);
        WandscapeApis.setTouristApi(new TouristApiImpl());
        tavernApi = new TavernApiImpl();
        WandscapeApis.setTavernApi(tavernApi);

        // Register config loaders with data loader
        configLoader.registerWith(DATA_LOADER);
        ROAD_PRESET_LOADER.registerWith(DATA_LOADER);

        // Production recipe loader
        PRODUCTION_RECIPE_LOADER = new ProductionRecipeLoader(DATA_LOADER, ELEMENT_MAPPING_LOADER);

        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            WandscapeClient.init(modEventBus);
        }
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        com.wsteam.wandscape.foundation.log.LogConfig.load();
        WandscapeApis.setWandApi(WAND_API);
        WandscapeApis.setElementApi(ELEMENT_API);
        Log.info(com.wsteam.wandscape.foundation.log.LogCategory.BOOTSTRAP, "Wandscape common setup — wand, element, buildings, npc ready");
    }

    private void onModConfig(ModConfigEvent event) {
        if (event.getConfig().getSpec() == Config.SPEC && Config.SPEC.isLoaded()) {
            if (Config.DEBUG.get()) {
                com.wsteam.wandscape.foundation.log.LogConfig.setRootLevel(com.wsteam.wandscape.foundation.log.LogLevel.DEBUG);
            }
        }
    }

    private void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistry.register(event);
    }

    private void onEntityAttributeCreation(EntityAttributeCreationEvent event) {
        event.put(WANDSCAPE_NPC.get(), WandscapeNpc.createAttributes().build());
        event.put(EVIL_MAGE.get(), WandscapeNpc.createAttributes().build());
        event.put(TOURIST.get(), TouristEntity.createAttributes().build());
    }

    @SubscribeEvent
    public void onAddReloadListener(AddServerReloadListenersEvent event) {
        event.addListener(net.minecraft.resources.Identifier.fromNamespaceAndPath(MODID, "content"), DATA_LOADER);
        event.addListener(net.minecraft.resources.Identifier.fromNamespaceAndPath(MODID, "balance"), BALANCE_LOADER);
        event.addListener(net.minecraft.resources.Identifier.fromNamespaceAndPath(MODID, "default_recipe_unlocks"), DEFAULT_RECIPE_UNLOCKS);
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        Log.info(TAG, "Wandscape server starting — bootstrapping engine...");
        buildingApi.setLevel(event.getServer().overworld());
        var runtime = EngineBootstrap.bootstrap();

        // Register unified metrics facade (after bootstrap, before any consumer queries it)
        var metricsService = ColonyStatusService.create();
        com.wsteam.wandscape.api.WandscapeApis.setColonyStatusApi(metricsService);
        Log.info(TAG, "ColonyStatusService registered");

        // Register server-authoritative tutorial progress evaluator
        com.wsteam.wandscape.api.WandscapeApis.setTutorialApi(
                new com.wsteam.wandscape.content.tutorial.service.TutorialProgressService());
        Log.info(TAG, "TutorialProgressService registered");

        BuildCompleteListener.register();
        DemolishCompleteListener.register();
        // 《世界应答》持续效果（移山填海这类）：注册 tick/登出/换维度/关服四条回滚路径
        com.wsteam.wandscape.content.magic.worldresponse.WorldResponseEffects.register();
        com.wsteam.wandscape.content.building.wonder.WonderTriggerRegistry.init();
        // Rebuild colony spatial index from saved data
        var colonyApi = com.wsteam.wandscape.api.WandscapeApis.getColonyApiSilently();
        if (colonyApi instanceof ColonyApiImpl impl) {
            impl.rebuildFromSavedData();
        }

        // Wire decoration bonus cache to contribution registry
        if (decorationBonusSystem != null) {
            var savedData = BuildingSavedData.get(event.getServer().overworld());
            if (savedData != null && savedData.getContributionRegistry() != null) {
                savedData.getContributionRegistry()
                        .setDecorationBonusCache(decorationBonusSystem.getCache());
            }
        }

        // Wire production loaders to block interact executor
        WandscapeBlockInteractExecutor.setElementMappingLoader(ELEMENT_MAPPING_LOADER);
        WandscapeBlockInteractExecutor.setProductionRecipeLoader(PRODUCTION_RECIPE_LOADER);
        ProductionEligibility.setProductionRecipeLoader(PRODUCTION_RECIPE_LOADER);

        // 原版合成树：建图 + 按镇重推解锁（配方表没变就只花几次哈希查找）
        ProductionRecipeManager.resyncTree(event.getServer());

        // Load element seeds for Item Workshop decomposition
        try {
            var cl = Wandscape.class.getClassLoader();
            var is = cl.getResourceAsStream("data/wandscape/element_seeds.json");
            if (is != null) {
                String seedJson = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                is.close();
                ELEMENT_MAPPING_LOADER.loadSeedValues(seedJson);
                Log.info(TAG, "Loaded {} element seeds for decomposition",
                        ELEMENT_MAPPING_LOADER.getSeedCount());
            } else {
                Log.warn(TAG, "element_seeds.json not found on classpath");
            }
        } catch (Exception e) {
            Log.warn(TAG, "Failed to load element_seeds.json: {}", e.getMessage());
        }

        // ---- Road system ----
        RoadSegmentListener.register();

        // Load persisted tasks from previous session
        ServerLevel level = event.getServer().overworld();
        var world = runtime.getWorld();
        if (world != null && world.taskPool != null) {
            var saved = TaskPoolSavedData.getOrCreate(level, world.taskPool, world.buildingTaskPool);
            // Mark dirty when pool changes so SavedData writes to disk
            world.taskPool.onChanged = saved::setDirty;
            if (world.buildingTaskPool != null) {
                world.buildingTaskPool.onChanged = saved::setDirty;
                world.buildingTaskPool.rebuildFromPool(world.taskPool);
            }
            Log.info(TAG, "Task persistence wired — pool has {} active tasks", world.taskPool.size());
        }

        // Chunk load manager — force-loads active building footprints on demand so
        // colonies keep building/producing while their chunks are unloaded.
        ChunkLoadManager.get().init(level);

        // Road persistence + API
        var roadSaved = RoadSavedData.getOrCreate(level);
        WandscapeApis.setRoadApi(new RoadApiImpl());
        Log.info(TAG, "Road system wired — {} edges persisted", roadSaved.getNetwork().edgeCount());

        // Tavern recruit storage
        var recruitStorage = TavernRecruitStorage.getOrCreate(level);
        tavernApi.setStorage(recruitStorage);
        Log.info(TAG, "Tavern recruit storage wired");

        // Oath ring per-player storage (eagerly load so ring interactions never hit a null instance)
        OathRingSavedData.get(event.getServer());
        // Scepter marks per-colony storage (庇护/敌对 标记长期持久化；预载避免首次使用读档延迟)
        ScepterMarksSavedData.get(event.getServer());
        Log.info(TAG, "Oath ring storage wired");

        // Colony level data
        var colonyLevelData = ColonyLevelData.getOrCreate(level);
        var colonyLevelManager = new ColonyLevelManager(colonyLevelData);
        ColonyLevelManager.setActive(colonyLevelManager);
        com.wsteam.wandscape.content.colony.ColonyApiImpl.get().setColonyLevelManager(colonyLevelManager);

        // Wire level-up event to engine EventBus
        if (world != null && world.eventBus != null) {
            colonyLevelManager.setLevelUpCallback(evt -> world.eventBus.emit(evt));
        }

        TouristSpawnSystem.setLevelManager(colonyLevelManager);
        Log.info(TAG, "Colony level system wired");

        // Tourist sim — drives unloaded tourists from data shadows.
        TouristSimSystem.register(level);
        Log.info(TAG, "Tourist sim system wired");

        // Exploration regions: point the loader at this world's generated tier, then price every
        // chest loot table nothing declares and write it down — so an unknown mod's chest pays out
        // something sensible instead of nothing, without re-pricing on every opening.
        // Declared regions always win over these.
        if (EXPLORATION_REGION_LOADER != null) {
            EXPLORATION_REGION_LOADER.setGeneratedDir(ExplorationRegionGenerator.generatedDir(level));
        }
        ExplorationRegionGenerator.generateMissing(level);

        // 扫描器导出的落盘骨架：哪怕一条内容都没有，也把两个空数据包目录建出来，
        // 玩家进存档就能看见建筑/道路该往哪放，不必去猜路径。幂等，已存在的文件不碰。
        ScannerExportDirs.ensureSkeleton(event.getServer());
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        Log.info(TAG, "Wandscape server stopped — resetting engine.");
        buildingApi.setLevel(null);
        ChunkLoadManager.get().reset();
        TouristSimSystem.reset();
        TouristSpotManager.getActive().clear(); // 静态单例跨世界存活，需清空幽灵占位/排队
        com.wsteam.wandscape.content.task.runtime.TaskRuntime.reset();
        ColonyLevelManager.reset();
        ExplorationRewardService.get().clearCache();
        com.wsteam.wandscape.content.warehouse.transport.ItemTransportManager.reset();
        EntityComponentBridge.INSTANCE.clear();
    }

    private int engineTickCount = 0;
    private int mcTickCount = 0;

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        var dispatcher = event.getDispatcher();

        // ── 面向玩家：玩法指令（只读免 op；变更类在各自 node 内以 hasPermission(2) 门控） ──
        var root = Commands.literal("wandscape")
                .then(ColonyCommand.node())
                .then(ElementCommand.node())
                .then(WarehouseCommand.node())
                .then(BuildingCommand.node())
                .then(RoadCommand.node())
                .then(NpcCommand.node())
                .then(TouristCommand.node())
                .then(TavernCommand.node())
                .then(RecoveryCommand.node())
                .then(GuardCommand.node())
                .then(GuideCommand.node())
                .then(RecipeCommand.node())
                .then(ResponseCommand.node());

        // ── 开发者/调试：一律藏到 /wandscape test（整棵 op-2，普通玩家补全里不可见） ──
        root.then(Commands.literal("test")
                .requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                .executes(SpawnAllBuildingsCommand::startDefault)
                .then(SpawnAllBuildingsCommand.node())
                .then(LogCommand.node())
                .then(AuditElementsCommand.node())
                .then(FillBuildingCommand.fillNode())
                .then(PublishBlueprintCommand.buildNode())
                .then(MagicCommand.node())
                .then(TransportCommand.node())
                .then(TouristCommand.devNode())
                .then(TavernCommand.devNode())
                .then(RoadStudioCommand.node())
                .then(SplineEditorCommand.node())
                .then(RecipeCommand.node())
                .then(RecoveryCommand.devNode())
                .then(WonderTestCommand.node()));

        // ── Curios 兼容：法师饰品槽位管理（仅 Curios 加载时注册，避免无 Curios 时缺类崩溃） ──
        if (com.wsteam.wandscape.compat.curios.CuriosCompat.isLoaded()) {
            root.then(com.wsteam.wandscape.compat.curios.CuriosCommand.node());
        }
        dispatcher.register(root);
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            ProjectionNetwork.removeByUuid(sp.getUUID());
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        // Colony ambient: 建筑包围盒+20格内玩家昼夜环境音门控（服务端判断+发包）
        ColonyAmbientTracker.tick(event.getServer());

        // Debug: /wandscape test all 的建筑批量生成（按预算摊到多个 tick）
        SpawnAllBuildingsCommand.tick();

        // Magic cast: 法阵动画结束后生成信标光束（不依赖 ECS）
        MagicCastManager.tick();

        // Altar: 每 tick 推进所有祭坛的魔法冷却（SavedData，按祭坛独立）
        AltarCastHandler.tick(event.getServer().overworld());

        // Iron's Spells compat: 推进持续施法与长蓄力法术
        if (com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCompat.isLoaded()) {
            com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCaster.tickAll();
        }

        // Goety compat: 推进持续引导与长蓄力法术
        if (com.wsteam.wandscape.compat.goety.GoetyCompat.isLoaded()) {
            com.wsteam.wandscape.compat.goety.GoetyCaster.tickAll();
        }

        var rt = com.wsteam.wandscape.content.task.runtime.TaskRuntime.getActive();
        if (rt == null) return;
        var world = rt.getWorld();

        mcTickCount++;

        // ①g1 Tick projectile dodge (walk away from incoming hostile arrows/skulls; throttled)
        ProjectileDodge.tick(world);

        // ①h Tick raid trigger scanner + victory tracker (colonies live in the overworld)
        var raidLevel = event.getServer().overworld();
        if (raidLevel != null) {
            RaidTriggerScanner.INSTANCE.tick(raidLevel);
            ColonyRaidTracker.INSTANCE.tick(raidLevel);
        }

        // ② Sync MC entity positions → ECS
        EntityComponentBridge.INSTANCE.syncPositions(world);

        // ②a 对账清理被外部模组移除的第三方工作者（它们不会走本模组的 onRemovedFromLevel）
        if (colonyWorkerApi != null) {
            colonyWorkerApi.tick();
        }

        // ②b Flush any NPCs that loaded before the engine was ready
        EntityComponentBridge.INSTANCE.flushDeferredJoins(world);

        // ③ Task runtime tick (executors + ECS world)
        engineTickCount++;
        rt.tick(event.getServer().overworld());

        // Heartbeat every ~5 seconds (100 MC ticks)
        if (mcTickCount % 100 == 0) {
            Log.debug(com.wsteam.wandscape.foundation.log.LogCategory.BOOTSTRAP, "engine", "engineTick=#{} mcTick=#{} — entities={} tasks_in_pool={} pendingAsync={}",
                    engineTickCount, mcTickCount,
                    world.getNextEntityId() - 1,
                    world.taskPool != null ? world.taskPool.size() : 0,
                    world.hasPendingAsyncOps() ? 1 : 0);
        }
    }

    @SubscribeEvent
    public void onDatapackSync(net.neoforged.neoforge.event.OnDatapackSyncEvent event) {
        // /reload 换了配方表就重建合成树并重推解锁；玩家加入时配方表没换，这一步只是几次哈希查找
        ProductionRecipeManager.resyncTree(event.getPlayerList().getServer());

        var rawJsons = configLoader.getRawJsons();
        List<String> jsonList = new java.util.ArrayList<>();
        for (var json : rawJsons.values()) {
            jsonList.add(json.toString());
        }
        int totalConfigs = jsonList.size();
        int totalChunksSent = 0;
        int totalCompressedBytes = 0;
        int configIndex = 0;
        for (String json : jsonList) {
            byte[] compressed = BuildingConfigCompressor.compress(json);
            totalCompressedBytes += compressed.length;
            int totalChunks = Math.max(1, (compressed.length
                    + BuildingConfigSyncChunkPacket.CHUNK_BYTES - 1)
                    / BuildingConfigSyncChunkPacket.CHUNK_BYTES);
            int chunkIndex = 0;
            for (int off = 0; off < compressed.length; off += BuildingConfigSyncChunkPacket.CHUNK_BYTES) {
                int len = Math.min(BuildingConfigSyncChunkPacket.CHUNK_BYTES,
                        compressed.length - off);
                var pkt = new BuildingConfigSyncChunkPacket(
                        configIndex, chunkIndex, totalChunks, totalConfigs,
                        java.util.Arrays.copyOfRange(compressed, off, off + len));
                if (event.getPlayer() != null) {
                    Net.toPlayer(event.getPlayer(), pkt);
                } else {
                    Net.toAll(pkt);
                }
                chunkIndex++;
                totalChunksSent++;
            }
            configIndex++;
        }
        Log.info(TAG, "Synced {} building configs ({} chunks, {} compressed bytes) on DatapackSync",
                totalConfigs, totalChunksSent, totalCompressedBytes);

        // 其余 datapack 类目（魔法定/法杖预设/生产配方/元素映射等）同步给客户端：这些只在服务端
        // reload 读到 data/，专用服务器客户端进程拿不到（JEI 无配方、创造栏 NBT 变体缺失），
        // 故每类目原始 JSON 压成一个载荷分块下发。建筑配置已走上面的独立同步，这里排除。
        var rawByCategory = DATA_LOADER.getRawByCategory();
        if (rawByCategory != null && !rawByCategory.isEmpty()) {
            java.util.List<String> filesToSync = new java.util.ArrayList<>();
            for (var cat : rawByCategory.keySet()) {
                if ("buildings".equals(cat)) continue;
                if (rawByCategory.get(cat) != null && !rawByCategory.get(cat).isEmpty()) {
                    filesToSync.add(cat);
                }
            }
            filesToSync.sort(String::compareTo);
            int fileIndex = 0;
            int syncChunks = 0;
            long syncBytes = 0;
            for (String category : filesToSync) {
                var files = rawByCategory.get(category);
                com.google.gson.JsonObject root = new com.google.gson.JsonObject();
                root.addProperty("category", category);
                com.google.gson.JsonObject data = new com.google.gson.JsonObject();
                java.util.List<String> ids = new java.util.ArrayList<>(files.keySet());
                ids.sort(String::compareTo);
                for (String id : ids) {
                    data.add(id, files.get(id));
                }
                root.add("data", data);
                byte[] compressed = BuildingConfigCompressor.compress(root.toString());
                syncBytes += compressed.length;
                int totalChunks = Math.max(1, (compressed.length
                        + DatapackDataSyncChunkPacket.CHUNK_BYTES - 1)
                        / DatapackDataSyncChunkPacket.CHUNK_BYTES);
                int chunkIndex = 0;
                for (int off = 0; off < compressed.length; off += DatapackDataSyncChunkPacket.CHUNK_BYTES) {
                    int len = Math.min(DatapackDataSyncChunkPacket.CHUNK_BYTES, compressed.length - off);
                    var pkt = new DatapackDataSyncChunkPacket(
                            fileIndex, chunkIndex, totalChunks, filesToSync.size(),
                            java.util.Arrays.copyOfRange(compressed, off, off + len));
                    if (event.getPlayer() != null) {
                        Net.toPlayer(event.getPlayer(), pkt);
                    } else {
                        Net.toAll(pkt);
                    }
                    chunkIndex++;
                    syncChunks++;
                }
                fileIndex++;
            }
            Log.info(TAG, "Synced {} datapack data categories ({} chunks, {} compressed bytes) on DatapackSync",
                    fileIndex, syncChunks, syncBytes);
        }
    }
}

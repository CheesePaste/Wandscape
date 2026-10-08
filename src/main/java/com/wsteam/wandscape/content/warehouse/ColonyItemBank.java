package com.wsteam.wandscape.content.warehouse;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.util.ItemKey;
import com.wsteam.wandscape.content.element.event.ElementBalanceChangedEvent;
import com.wsteam.wandscape.content.warehouse.event.WarehouseElementChangedEvent;
import com.wsteam.wandscape.content.warehouse.event.WarehouseItemChangedEvent;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.common.NeoForge;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Per-level persistent item bank shared by all colonies.
 *
 * <p>Items survive warehouse block destruction — the warehouse is just a
 * terminal; the bank is the source of truth.
 *
 * <p>Reservations are in-memory only (not persisted across restart).
 */
public class ColonyItemBank extends SavedData {
    private static final String TAG = "ColonyItemBank";
    private static final String DATA_NAME = "wandscape_colony_items";

    // NBT keys
    private static final String TAG_COLONIES = "colonies";
    private static final String TAG_COLONY_ID = "colony_id";
    private static final String TAG_ITEMS = "items";
    private static final String TAG_ENTRY_KEY = "key";
    private static final String TAG_ENTRY_NBT = "nbt";
    private static final String TAG_ENTRY_COUNT = "count";
    private static final String TAG_ELEMENTS = "elements";
    private static final String TAG_ELEMENT_TYPE = "type";
    private static final String TAG_ELEMENT_AMOUNT = "amount";
    private static final String TAG_SEEDED = "seeded";
    private static final String TAG_SEEDED_ID = "id";
    private static final String TAG_PURCHASE_COUNT = "purchases";
    private static final String TAG_PLAYER_DEPOSITS = "player_deposits";
    private static final String TAG_PLAYER_SYNTHESIZES = "player_synthesizes";
    private static final String TAG_GATHER_PUBLISHES = "gather_publishes";
    private static final String TAG_PLAYER_ROAD_PLACES = "player_road_places";
    // colonyId → items
    private final Map<UUID, Map<ItemKey, Long>> storage = new ConcurrentHashMap<>();
    // colonyId → used item capacity (total item count across all ledger entries; element ledger excluded)
    private final Map<UUID, Long> usedCounts = new ConcurrentHashMap<>();
    // colonyId → elements
    private final Map<UUID, Map<ElementType, Long>> elementStorage = new ConcurrentHashMap<>();
    /** Colonies that already received the initial element seed (persisted). */
    private final Set<UUID> seededColonies = ConcurrentHashMap.newKeySet();
    /** colonyId → cumulative tourist purchases (persisted, drives onboarding step 6). */
    private final Map<UUID, Long> purchaseCounts = new ConcurrentHashMap<>();
    /** colonyId → cumulative player-initiated warehouse deposits (persisted, onboarding step 3). */
    private final Map<UUID, Long> playerDepositCounts = new ConcurrentHashMap<>();
    /** colonyId → cumulative player-published workstation synthesize requests (onboarding step 5). */
    private final Map<UUID, Long> playerSynthesizeCounts = new ConcurrentHashMap<>();
    /** colonyId → cumulative player-published node gather tasks (onboarding step 8). */
    private final Map<UUID, Long> gatherPublishedCounts = new ConcurrentHashMap<>();
    /** colonyId → cumulative manual road placements (onboarding step 6). */
    private final Map<UUID, Long> playerRoadPlaceCounts = new ConcurrentHashMap<>();
    // In-memory reservations (not persisted)
    private final Map<UUID, Map<ItemKey, Long>> reservations = new ConcurrentHashMap<>();

    public interface ElementChangeCallback {
        void onElementChanged(UUID colonyId, ElementType type, long newAmount, long delta);
    }

    public interface ItemChangeCallback {
        void onItemChanged(UUID colonyId, ItemKey itemKey, long newCount, long delta);
    }

    /**
     * Signals element balance changes. Defaults to broadcasting NeoForge events
     * (ElementBalanceChangedEvent and WarehouseElementChangedEvent).
     */
    private static ElementChangeCallback elementChangeNotifier =
            (colonyId, type, newAmount, delta) -> {
                NeoForge.EVENT_BUS.post(new ElementBalanceChangedEvent(colonyId));
                if (type != null) {
                    NeoForge.EVENT_BUS.post(new WarehouseElementChangedEvent(colonyId, type, newAmount, delta));
                }
            };

    /**
     * Signals item stack changes. Defaults to broadcasting WarehouseItemChangedEvent.
     */
    private static ItemChangeCallback itemChangeNotifier =
            (colonyId, key, newCount, delta) -> {
                NeoForge.EVENT_BUS.post(new WarehouseItemChangedEvent(colonyId, key, newCount, delta));
            };

    /** Replace the notifier and return the previous one (test seam). */
    static Consumer<UUID> setElementBalanceNotifier(Consumer<UUID> notifier) {
        ElementChangeCallback previous = elementChangeNotifier;
        elementChangeNotifier = (colonyId, type, newAmount, delta) -> notifier.accept(colonyId);
        return colonyId -> previous.onElementChanged(colonyId, null, 0, 0);
    }

    public static void setElementChangeNotifier(ElementChangeCallback notifier) {
        elementChangeNotifier = notifier;
    }

    public static void setItemChangeNotifier(ItemChangeCallback notifier) {
        itemChangeNotifier = notifier;
    }
    // ── Factory ──

    public static final SavedDataType<ColonyItemBank> FACTORY = new SavedDataType<>(
            net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
            level -> new ColonyItemBank(),
            level -> CompoundTag.CODEC.xmap(
                    tag -> load(tag, java.util.Objects.requireNonNull(level).registryAccess()),
                    data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(level).registryAccess())));

    public static ColonyItemBank get(Level level) {
        return level.getServer().overworld()
                .getDataStorage()
                .computeIfAbsent(FACTORY);
    }

    // ════════════════════════════════════════════════════════════
    //  Query
    // ════════════════════════════════════════════════════════════

    public long count(UUID colonyId, ItemKey key) {
        Map<ItemKey, Long> items = storage.get(colonyId);
        return items != null ? items.getOrDefault(key, 0L) : 0L;
    }

    public long available(UUID colonyId, ItemKey key) {
        long total = count(colonyId, key);
        Map<ItemKey, Long> res = reservations.get(colonyId);
        long reserved = res != null ? res.getOrDefault(key, 0L) : 0L;
        return Math.max(0, total - reserved);
    }

    public Map<ItemKey, Long> getSnapshot(UUID colonyId) {
        Map<ItemKey, Long> items = storage.get(colonyId);
        return items != null ? Map.copyOf(items) : Map.of();
    }

    // ── 仓库容量（物品账本总量上限；元素独立存储不计入）──

    /** 容量短缺的伪资源 id：把满仓的生产任务标记为\"仓库容量不足\"并回队列等待。 */
    public static final String CAPACITY_SHORTAGE_RESOURCE = "warehouse_capacity";

    /** Config 每座仓库的建筑容量；0 = 关闭容量机制（不设限）。 */
    public static int capacityPerWarehouse() {
        return Config.WAREHOUSE_ITEM_CAPACITY.get();
    }

    /**
     * 殖民地仓库容量上限 = 该殖民地「仓库(storage)」建筑数 × 每座容量；没有独立仓库
     * 建筑（市政厅临时存取期）按 1 座计，保证容量概念始终成立。容量机制关闭(Config=0)时
     * 返回 0，调用方按不设限处理。
     */
    public static long capacityFor(UUID colonyId) {
        int per = capacityPerWarehouse();
        if (per <= 0) return 0;
        long buildings = countStorageBuildings(colonyId);
        if (buildings < 1) buildings = 1;
        return buildings * (long) per;
    }

    /** 该殖民地已注册的仓库建筑数量；建筑查询不可用/异常时按 1 座兜底（不因统计失败锁死）。 */
    private static long countStorageBuildings(UUID colonyId) {
        var api = com.wsteam.wandscape.api.WandscapeApis.getBuildingApiSilently();
        if (api == null || colonyId == null) return 1;
        try {
            long count = 0;
            for (var bd : api.getColonyBuildings(colonyId)) {
                if ("storage".equals(bd.getCategory())) count++;
            }
            return count;
        } catch (Throwable t) {
            Log.warn(TAG, "countStorageBuildings failed: {}", t.getMessage());
            return 1;
        }
    }

    /** 殖民地当前已占用物品容量（物品账本所有条目 count 之和）。 */
    public long usedItems(UUID colonyId) {
        return usedCounts.getOrDefault(colonyId, 0L);
    }

    /** 剩余容量；上限返回 0（机制关闭 = 不限）时恒为 Long.MAX_VALUE。 */
    public long remainingCapacity(UUID colonyId) {
        long cap = capacityFor(colonyId);
        if (cap <= 0) return Long.MAX_VALUE;
        return Math.max(0, cap - usedItems(colonyId));
    }

    /** 再入账 amount 件物品是否会超出容量上限（机制关闭 = 不限，恒可）。 */
    public boolean hasCapacity(UUID colonyId, long amount) {
        if (amount <= 0) return true;
        long cap = capacityFor(colonyId);
        if (cap <= 0) return true;
        return usedItems(colonyId) + amount <= cap;
    }

    /**
     * 带容量校验的入账：放得下则入账并返回 true；放不下返回 false 且不产生任何变更。
     * 供\"新物品入仓\"路径（玩家存入、NPC 合成/制作产出）使用；净零归还/退款路径走 {@link #add}，
     * 只把刚从仓库取出的东西还回，不允许它们把殖民地资产卡死。
     */
    public boolean tryAdd(UUID colonyId, ItemKey key, long amount) {
        if (amount <= 0) return true;
        if (!hasCapacity(colonyId, amount)) return false;
        add(colonyId, key, amount);
        return true;
    }

    /** All colonies that have items stored. */
    public Set<UUID> getColonyIds() {
        Set<UUID> ids = new HashSet<>(storage.keySet());
        ids.addAll(elementStorage.keySet());
        return Set.copyOf(ids);
    }

    // ── Element query ──

    public long countElement(UUID colonyId, ElementType type) {
        Map<ElementType, Long> map = elementStorage.get(colonyId);
        return map != null ? map.getOrDefault(type, 0L) : 0L;
    }

    public Map<ElementType, Long> getElementSnapshot(UUID colonyId) {
        Map<ElementType, Long> map = elementStorage.get(colonyId);
        return map != null ? Map.copyOf(map) : Map.of();
    }

    /** Cumulative number of items tourists have purchased from this colony's shops. */
    public long getPurchaseCount(UUID colonyId) {
        return purchaseCounts.getOrDefault(colonyId, 0L);
    }

    /** Cumulative number of times a player deposited items into this colony's warehouse. */
    public long getPlayerDepositCount(UUID colonyId) {
        return playerDepositCounts.getOrDefault(colonyId, 0L);
    }

    /** Cumulative number of synthesize requests a player published at this colony's workstation. */
    public long getPlayerSynthesizeCount(UUID colonyId) {
        return playerSynthesizeCounts.getOrDefault(colonyId, 0L);
    }

    /** Cumulative number of gather tasks a player published at this colony's nodes. */
    public long getGatherPublishedCount(UUID colonyId) {
        return gatherPublishedCounts.getOrDefault(colonyId, 0L);
    }

    /** Cumulative number of roads a player manually placed for this colony. */
    public long getPlayerRoadPlaceCount(UUID colonyId) {
        return playerRoadPlaceCounts.getOrDefault(colonyId, 0L);
    }

    /** Whether this colony has already received the initial element seed. */
    public boolean isSeeded(UUID colonyId) {
        return seededColonies.contains(colonyId);
    }

    /** Mark a colony as seeded so it never receives the starter elements twice. */
    public void markSeeded(UUID colonyId) {
        seededColonies.add(colonyId);
        setDirty();
    }

    // ════════════════════════════════════════════════════════════
    //  Mutate
    // ════════════════════════════════════════════════════════════

    /** Add amount of element type to colony storage. */
    public void addElement(UUID colonyId, ElementType type, long amount) {
        if (amount <= 0) return;
        long newAmount = elementStorage.computeIfAbsent(colonyId, k -> new ConcurrentHashMap<>())
                .merge(type, amount, Long::sum);
        setDirty();
        if (elementChangeNotifier != null) {
            elementChangeNotifier.onElementChanged(colonyId, type, newAmount, amount);
        }
        Log.info(TAG, "[BANK] AddElement:%s".formatted(type.name()));
    }

    /** Record one successful tourist purchase for the colony. */
    public void recordPurchase(UUID colonyId) {
        purchaseCounts.merge(colonyId, 1L, Long::sum);
        setDirty();
    }

    /** Record a player deposit into the colony warehouse (drives onboarding step 3). */
    public void recordPlayerDeposit(UUID colonyId) {
        playerDepositCounts.merge(colonyId, 1L, Long::sum);
        setDirty();
    }

    /** Record a player-published workstation synthesize request (onboarding step 5). */
    public void recordPlayerSynthesize(UUID colonyId) {
        playerSynthesizeCounts.merge(colonyId, 1L, Long::sum);
        setDirty();
    }

    /** Record a player-published node gather task (onboarding step 8). */
    public void recordGatherPublished(UUID colonyId) {
        gatherPublishedCounts.merge(colonyId, 1L, Long::sum);
        setDirty();
    }

    /** Record a manually placed road for the colony (onboarding step 6). */
    public void recordPlayerRoadPlace(UUID colonyId) {
        playerRoadPlaceCounts.merge(colonyId, 1L, Long::sum);
        setDirty();
    }

    /** Consume amount of element type. Returns false if insufficient. */
    public boolean consumeElement(UUID colonyId, ElementType type, long amount) {
        if (amount <= 0) return true;
        Map<ElementType, Long> map = elementStorage.get(colonyId);
        if (map == null) return false;
        long current = map.getOrDefault(type, 0L);
        if (current < amount) return false;
        long remaining = current - amount;
        if (remaining <= 0) {
            map.remove(type);
        } else {
            map.put(type, remaining);
        }
        setDirty();
        if (elementChangeNotifier != null) {
            elementChangeNotifier.onElementChanged(colonyId, type, Math.max(0, remaining), -amount);
        }
        Log.info(TAG, "[BANK] consumeElement:%s".formatted(type.name()));
        return true;
    }

    public void add(UUID colonyId, ItemKey key, long amount) {
        if (amount <= 0) return;
        long newCount = storage.computeIfAbsent(colonyId, k -> new ConcurrentHashMap<>())
                .merge(key, amount, Long::sum);
        usedCounts.merge(colonyId, amount, Long::sum);
        setDirty();
        if (itemChangeNotifier != null) {
            itemChangeNotifier.onItemChanged(colonyId, key, newCount, amount);
        }
    }

    public boolean consume(UUID colonyId, ItemKey key, long amount) {
        if (amount <= 0) return true;
        if (count(colonyId, key) < amount) return false;
        Map<ItemKey, Long> items = storage.get(colonyId);
        if (items == null) return false;
        long newCount = items.get(key) - amount;
        if (newCount <= 0) {
            items.remove(key);
        } else {
            items.put(key, newCount);
        }
        usedCounts.computeIfPresent(colonyId, (id, used) -> Math.max(0, used - amount));
        if (items.isEmpty()) {
            storage.remove(colonyId);
            usedCounts.remove(colonyId);
        }
        setDirty();
        if (itemChangeNotifier != null) {
            itemChangeNotifier.onItemChanged(colonyId, key, Math.max(0, newCount), -amount);
        }
        return true;
    }

    // ════════════════════════════════════════════════════════════
    //  Reservation (in-memory)
    // ════════════════════════════════════════════════════════════

    public boolean reserve(UUID colonyId, ItemKey key, long amount) {
        if (available(colonyId, key) < amount) return false;
        Log.info(TAG, "[BANK] reserve:%s".formatted(key.itemId()));
        reservations.computeIfAbsent(colonyId, k -> new ConcurrentHashMap<>())
                .merge(key, amount, Long::sum);
        return true;
    }

    public boolean commit(UUID colonyId, ItemKey key, long amount) {
        Map<ItemKey, Long> res = reservations.get(colonyId);
        long reserved = res != null ? res.getOrDefault(key, 0L) : 0L;
        if (reserved < amount) return false;
        boolean ok = consume(colonyId, key, amount);
        if (ok && res != null) {
            long newRes = reserved - amount;
            if (newRes <= 0) res.remove(key);
            else res.put(key, newRes);
        }
        Log.info(TAG, "[BANK] commit:%s".formatted(key.itemId()));
        return ok;
    }

    public void release(UUID colonyId, ItemKey key, long amount) {
        Map<ItemKey, Long> res = reservations.get(colonyId);
        if (res == null) return;
        long reserved = res.getOrDefault(key, 0L);
        if (reserved <= amount) {
            res.remove(key);
        } else {
            res.put(key, reserved - amount);
        }
    }

    // ════════════════════════════════════════════════════════════
    //  NBT persistence
    // ════════════════════════════════════════════════════════════

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag coloniesTag = new ListTag();

        Set<UUID> allColonies = new HashSet<>(storage.keySet());
        allColonies.addAll(elementStorage.keySet());
        allColonies.addAll(purchaseCounts.keySet());
        allColonies.addAll(playerDepositCounts.keySet());
        allColonies.addAll(playerSynthesizeCounts.keySet());
        allColonies.addAll(gatherPublishedCounts.keySet());
        allColonies.addAll(playerRoadPlaceCounts.keySet());

        for (UUID colonyId : allColonies) {
            CompoundTag colonyTag = new CompoundTag();
            colonyTag.store(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC, colonyId);

            // Items
            Map<ItemKey, Long> items = storage.get(colonyId);
            if (items != null && !items.isEmpty()) {
                ListTag itemsTag = new ListTag();
                for (var itemEntry : items.entrySet()) {
                    CompoundTag itemTag = new CompoundTag();
                    itemTag.putString(TAG_ENTRY_KEY, itemEntry.getKey().itemId());
                    if (itemEntry.getKey().nbt() != null) {
                        itemTag.put(TAG_ENTRY_NBT, itemEntry.getKey().nbt());
                    }
                    itemTag.putLong(TAG_ENTRY_COUNT, itemEntry.getValue());
                    itemsTag.add(itemTag);
                }
                colonyTag.put(TAG_ITEMS, itemsTag);
            }

            // Elements
            Map<ElementType, Long> elements = elementStorage.get(colonyId);
            if (elements != null && !elements.isEmpty()) {
                ListTag elementsTag = new ListTag();
                for (var elemEntry : elements.entrySet()) {
                    CompoundTag elemTag = new CompoundTag();
                    elemTag.putString(TAG_ELEMENT_TYPE, elemEntry.getKey().name());
                    elemTag.putLong(TAG_ELEMENT_AMOUNT, elemEntry.getValue());
                    elementsTag.add(elemTag);
                }
                colonyTag.put(TAG_ELEMENTS, elementsTag);
            }

            // Cumulative tourist purchases
            long purchases = purchaseCounts.getOrDefault(colonyId, 0L);
            if (purchases > 0) {
                colonyTag.putLong(TAG_PURCHASE_COUNT, purchases);
            }

            // Onboarding player-action counters (saved only when non-zero)
            long deposits = playerDepositCounts.getOrDefault(colonyId, 0L);
            if (deposits > 0) colonyTag.putLong(TAG_PLAYER_DEPOSITS, deposits);
            long synthesizes = playerSynthesizeCounts.getOrDefault(colonyId, 0L);
            if (synthesizes > 0) colonyTag.putLong(TAG_PLAYER_SYNTHESIZES, synthesizes);
            long gathers = gatherPublishedCounts.getOrDefault(colonyId, 0L);
            if (gathers > 0) colonyTag.putLong(TAG_GATHER_PUBLISHES, gathers);
            long roadPlaces = playerRoadPlaceCounts.getOrDefault(colonyId, 0L);
            if (roadPlaces > 0) colonyTag.putLong(TAG_PLAYER_ROAD_PLACES, roadPlaces);

            coloniesTag.add(colonyTag);
        }
        tag.put(TAG_COLONIES, coloniesTag);

        // Persist seeded markers so each colony receives the starter elements exactly once.
        if (!seededColonies.isEmpty()) {
            ListTag seededTag = new ListTag();
            for (UUID id : seededColonies) {
                CompoundTag entry = new CompoundTag();
                entry.store(TAG_SEEDED_ID, net.minecraft.core.UUIDUtil.CODEC, id);
                seededTag.add(entry);
            }
            tag.put(TAG_SEEDED, seededTag);
        }
        return tag;
    }

    private static ColonyItemBank load(CompoundTag tag, HolderLookup.Provider registries) {
        ColonyItemBank bank = new ColonyItemBank();
        ListTag coloniesTag = tag.getListOrEmpty(TAG_COLONIES);
        for (int i = 0; i < coloniesTag.size(); i++) {
            CompoundTag colonyTag = coloniesTag.getCompoundOrEmpty(i);
            UUID colonyId = colonyTag.read(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow();

            // Items
            Map<ItemKey, Long> items = new ConcurrentHashMap<>();
            if (colonyTag.contains(TAG_ITEMS)) {
                ListTag itemsTag = colonyTag.getListOrEmpty(TAG_ITEMS);
                for (int j = 0; j < itemsTag.size(); j++) {
                    CompoundTag itemTag = itemsTag.getCompoundOrEmpty(j);
                    String key = itemTag.getStringOr(TAG_ENTRY_KEY, "");
                    CompoundTag nbt = itemTag.contains(TAG_ENTRY_NBT)
                            ? itemTag.getCompoundOrEmpty(TAG_ENTRY_NBT) : null;
                    long count = itemTag.getLongOr(TAG_ENTRY_COUNT, 0L);
                    items.put(ItemKey.of(key, nbt), count);
                }
                bank.storage.put(colonyId, items);
                bank.usedCounts.put(colonyId, items.values().stream().mapToLong(Long::longValue).sum());
            }

            // Elements
            if (colonyTag.contains(TAG_ELEMENTS)) {
                Map<ElementType, Long> elements = new ConcurrentHashMap<>();
                ListTag elementsTag = colonyTag.getListOrEmpty(TAG_ELEMENTS);
                for (int j = 0; j < elementsTag.size(); j++) {
                    CompoundTag elemTag = elementsTag.getCompoundOrEmpty(j);
                    ElementType type = ElementType.valueOf(elemTag.getStringOr(TAG_ELEMENT_TYPE, ""));
                    long amount = elemTag.getLongOr(TAG_ELEMENT_AMOUNT, 0L);
                    elements.put(type, amount);
                }
                bank.elementStorage.put(colonyId, elements);
            }

            // Cumulative tourist purchases (absent on legacy saves → 0)
            if (colonyTag.contains(TAG_PURCHASE_COUNT)) {
                bank.purchaseCounts.put(colonyId, colonyTag.getLongOr(TAG_PURCHASE_COUNT, 0L));
            }

            // Onboarding player-action counters (absent on legacy saves → 0)
            if (colonyTag.contains(TAG_PLAYER_DEPOSITS)) {
                bank.playerDepositCounts.put(colonyId, colonyTag.getLongOr(TAG_PLAYER_DEPOSITS, 0L));
            }
            if (colonyTag.contains(TAG_PLAYER_SYNTHESIZES)) {
                bank.playerSynthesizeCounts.put(colonyId, colonyTag.getLongOr(TAG_PLAYER_SYNTHESIZES, 0L));
            }
            if (colonyTag.contains(TAG_GATHER_PUBLISHES)) {
                bank.gatherPublishedCounts.put(colonyId, colonyTag.getLongOr(TAG_GATHER_PUBLISHES, 0L));
            }
            if (colonyTag.contains(TAG_PLAYER_ROAD_PLACES)) {
                bank.playerRoadPlaceCounts.put(colonyId, colonyTag.getLongOr(TAG_PLAYER_ROAD_PLACES, 0L));
            }
        }

        // Read persisted seeded markers, then backfill from existing element ledgers:
        // migrates colonies seeded by the old session flag (avoids a one-off double seed)
        // and keeps spent-to-zero colonies seeded (the colonyId ledger key is never removed).
        if (tag.contains(TAG_SEEDED)) {
            ListTag seededTag = tag.getListOrEmpty(TAG_SEEDED);
            for (int i = 0; i < seededTag.size(); i++) {
                CompoundTag entry = seededTag.getCompoundOrEmpty(i);
                if (entry.read(TAG_SEEDED_ID, net.minecraft.core.UUIDUtil.CODEC).isPresent()) {
                    bank.seededColonies.add(entry.read(TAG_SEEDED_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow());
                }
            }
        }
        bank.seededColonies.addAll(bank.elementStorage.keySet());

        Log.info(TAG, "[BANK] Loaded {} colony item banks", bank.storage.size());
        return bank;
    }
}

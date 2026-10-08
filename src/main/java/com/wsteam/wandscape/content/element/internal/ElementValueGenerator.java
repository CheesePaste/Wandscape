package com.wsteam.wandscape.content.element.internal;
import com.wsteam.wandscape.content.task.ecs.World;

import com.google.gson.*;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class ElementValueGenerator {
    private static final String TAG = "ElementValueGenerator";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final double CRAFTING_EFFICIENCY = 1.0;
    private static final double SMELTING_EFFICIENCY = 1.0;
    private static final double STONECUTTING_EFFICIENCY = 1.0;
    private static final double SMITHING_EFFICIENCY = 1.0;
    private static final int MAX_ITERATIONS = 50;

    private final Level level;
    private final boolean dryRun;
    private final boolean force;
    private final Path outputDir;

    /** seed item_id → element values */
    private final Map<String, Map<ElementType, Long>> seedValues = new LinkedHashMap<>();
    /** computed item_id → element values */
    private final Map<String, Map<ElementType, Long>> knownValues = new LinkedHashMap<>();
    /** item_id → recipe nodes that produce this item */
    private final Map<String, List<RecipeNode>> recipeIndex = new LinkedHashMap<>();
    /** items that already have manual mappings (skip unless --force) */
    private final Set<String> manualItemIds = new HashSet<>();
    private final Set<String> manualBlockIds = new HashSet<>();

    private int recipesProcessed;
    private int iterationsRequired;
    private int filesSkipped;

    record IngredientSlot(
        List<String> itemOptions,
        List<String> remainingOptions
    ) {
        IngredientSlot {
            if (itemOptions.size() != remainingOptions.size())
                throw new IllegalArgumentException("itemOptions/remainingOptions size mismatch");
        }
    }

    /** Recipe kinds used in value resolution; keeps RecipeNode free of MC types. */
    enum RecipeKind {
        CRAFTING(CRAFTING_EFFICIENCY),
        SMELTING(SMELTING_EFFICIENCY),
        STONECUTTING(STONECUTTING_EFFICIENCY),
        SMITHING(SMITHING_EFFICIENCY);

        final double efficiency;

        RecipeKind(double efficiency) {
            this.efficiency = efficiency;
        }
    }

    record RecipeNode(
        String outputId,
        int outputCount,
        RecipeKind kind,
        List<IngredientSlot> slots
    ) {}

    record Resolution(Map<String, Map<ElementType, Long>> values, int iterations) {}

    public record GenerationReport(
        int seedsLoaded,
        int recipesProcessed,
        int iterationsRequired,
        int itemsResolved,
        int itemsUnresolved,
        int filesWritten,
        int filesSkipped,
        List<String> unresolvedSample,
        Map<String, List<String>> rootCauses
    ) {}

    public ElementValueGenerator(Level level, boolean dryRun, boolean force, Path outputDir) {
        this.level = level;
        this.dryRun = dryRun;
        this.force = force;
        this.outputDir = outputDir;
    }

    // ── Phase 0: Load seeds ──

    void loadSeeds(JsonObject root) {
        for (JsonElement elem : root.getAsJsonArray("seeds")) {
            JsonObject obj = elem.getAsJsonObject();
            String itemId = obj.get("item").getAsString();
            Map<ElementType, Long> values = ElementMaps.parse(obj, "values");
            if (!values.isEmpty()) {
                seedValues.put(itemId, values);
            }
        }
    }

    // ── Phase 1: Collect recipes ──

    @SuppressWarnings({ "unchecked", "rawtypes" })
    void collectRecipes() {
        if (!(level instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            throw new IllegalStateException("Element recipe generation requires a server level");
        }
        RecipeManager rm = serverLevel.recipeAccess();
        var displayContext = net.minecraft.world.item.crafting.display.SlotDisplayContext.fromLevel(level);

        List<RecipeType> types = List.of(
            RecipeType.CRAFTING,
            RecipeType.SMELTING,
            RecipeType.BLASTING,
            RecipeType.SMOKING,
            RecipeType.CAMPFIRE_COOKING,
            RecipeType.STONECUTTING,
            RecipeType.SMITHING
        );

        for (RecipeType type : types) {
            Collection<?> holders = rm.recipeMap().byType((RecipeType) type);
            for (Object obj : holders) {
                RecipeHolder<?> holder = (RecipeHolder<?>) obj;
                Recipe<?> recipe = holder.value();
                if (recipe.isSpecial()) continue;

                // 显示接口现在负责静态结果。多个不同输出表示动态配方，不能任取一个估价。
                List<ItemStack> outputs = recipe.display().stream()
                        .flatMap(display -> display.result().resolveForStacks(displayContext).stream())
                        .filter(stack -> !stack.isEmpty()).toList();
                if (outputs.isEmpty()) continue;
                ItemStack result = outputs.getFirst();
                if (outputs.stream().anyMatch(stack -> stack.getItem() != result.getItem()
                        || stack.getCount() != result.getCount())) {
                    Log.debug(TAG, "Skipping variable-output recipe {}", holder.id().identifier());
                    continue;
                }
                if (result.isEmpty()) continue;

                String outputId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
                int outputCount = result.getCount();

                List<Ingredient> ingredients = recipe.placementInfo().ingredients();
                if (ingredients.isEmpty()) continue;

                List<IngredientSlot> slots = new ArrayList<>();
                boolean allKnown = true;
                for (Ingredient ing : ingredients) {
                    ItemStack[] items = ing.items().map(item -> new ItemStack(item)).toArray(ItemStack[]::new);
                    if (items.length == 0) { allKnown = false; break; }
                    List<String> itemOpts = new ArrayList<>();
                    List<String> remainOpts = new ArrayList<>();
                    for (ItemStack is : items) {
                        Item item = is.getItem();
                        itemOpts.add(BuiltInRegistries.ITEM.getKey(item).toString());
                        var remaining = item.getCraftingRemainder(is);
                        if (remaining != null) {
                            remainOpts.add(BuiltInRegistries.ITEM.getKey(remaining.item().value()).toString());
                        } else {
                            remainOpts.add("");
                        }
                    }
                    slots.add(new IngredientSlot(itemOpts, remainOpts));
                }
                if (!allKnown || slots.isEmpty()) continue;

                RecipeNode node = new RecipeNode(outputId, outputCount, toKind(type), slots);
                recipeIndex.computeIfAbsent(outputId, k -> new ArrayList<>()).add(node);
                recipesProcessed++;
            }
        }
    }

    // ── Phase 2: Detect manual files ──

    void scanManualFiles(Path manualDir) throws IOException {
        if (!Files.isDirectory(manualDir)) return;

        try (var stream = Files.list(manualDir)) {
            for (Path file : stream.filter(p -> p.toString().endsWith(".json")).toList()) {
                String raw = Files.readString(file);
                JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
                if (obj.has("block")) {
                    manualBlockIds.add(obj.get("block").getAsString());
                }
                if (obj.has("item")) {
                    manualItemIds.add(obj.get("item").getAsString());
                }
            }
        }
    }

    // ── Phase 3: Iterate ──

    void iterate() {
        Resolution res = resolve(seedValues, recipeIndex, MAX_ITERATIONS);
        knownValues.clear();
        knownValues.putAll(res.values());
        iterationsRequired = res.iterations();
    }

    /**
     * Fixed-point value resolution. Unlike a single sweep, already-resolved
     * outputs are recomputed every pass, so a remaining-item subtraction
     * (e.g. milk bucket − returned bucket) takes effect even when the
     * remaining item's own recipe resolves in a later pass. Seed values are
     * authoritative and never overwritten by recipes.
     */
    static Resolution resolve(
            Map<String, Map<ElementType, Long>> seeds,
            Map<String, List<RecipeNode>> recipeIndex,
            int maxIterations) {
        Map<String, Map<ElementType, Long>> known = new LinkedHashMap<>(seeds);

        boolean changed = true;
        int iterations = 0;
        while (changed && iterations < maxIterations) {
            changed = false;
            iterations++;

            for (var entry : recipeIndex.entrySet()) {
                String outputId = entry.getKey();
                if (seeds.containsKey(outputId)) continue; // seeds are authoritative

                Map<ElementType, Long> best = null;
                for (RecipeNode node : entry.getValue()) {
                    Map<ElementType, Long> computed = computeFromNode(node, known);
                    if (computed == null || computed.isEmpty()) continue;
                    best = computed;
                    break; // first resolvable recipe wins (existing semantics)
                }
                if (best == null) continue; // not all ingredients resolved yet

                Map<ElementType, Long> current = known.get(outputId);
                if (current == null || !current.equals(best)) {
                    known.put(outputId, best);
                    changed = true;
                }
            }
        }
        return new Resolution(known, iterations);
    }

    private static Map<ElementType, Long> computeFromNode(
            RecipeNode node,
            Map<String, Map<ElementType, Long>> known) {
        Map<ElementType, Long> total = new HashMap<>();

        for (IngredientSlot slot : node.slots) {
            Map<ElementType, Long> best = null;  // net value (ingredient - remaining)
            for (int i = 0; i < slot.itemOptions().size(); i++) {
                String itemId = slot.itemOptions().get(i);
                Map<ElementType, Long> val = known.get(itemId);
                if (val == null) continue;

                // Net cost = ingredient value minus remaining item value (e.g. milk bucket - bucket)
                Map<ElementType, Long> net = new HashMap<>(val);
                String remainingId = slot.remainingOptions().get(i);
                if (!remainingId.isEmpty()) {
                    Map<ElementType, Long> remVal = known.get(remainingId);
                    if (remVal != null) {
                        subtractFrom(net, remVal);
                    }
                }

                if (best == null || totalValue(net) < totalValue(best)) {
                    best = net;
                }
            }
            if (best == null) return null; // not all ingredients resolved yet
            addTo(total, best);
        }

        if (total.isEmpty()) return null;

        double efficiency = node.kind().efficiency;
        Map<ElementType, Long> result = new HashMap<>();
        for (var entry : total.entrySet()) {
            long scaled = (long) (entry.getValue() * efficiency / node.outputCount);
            // floor at 1 for elements present in ingredients — prevents
            // low-value items like sticks from zeroing out due to truncation
            if (scaled <= 0 && entry.getValue() > 0) {
                scaled = 1;
            }
            if (scaled > 0) {
                result.put(entry.getKey(), scaled);
            }
        }
        return result;
    }

    private static long totalValue(Map<ElementType, Long> values) {
        long sum = 0;
        for (long v : values.values()) sum += v;
        return sum;
    }

    private static void addTo(Map<ElementType, Long> target, Map<ElementType, Long> source) {
        for (var entry : source.entrySet()) {
            target.merge(entry.getKey(), entry.getValue(), Long::sum);
        }
    }

    /** Subtract source values from target, removing any element that reaches <= 0. */
    private static void subtractFrom(Map<ElementType, Long> target, Map<ElementType, Long> source) {
        for (var entry : source.entrySet()) {
            Long current = target.get(entry.getKey());
            if (current == null) continue;
            long newVal = current - entry.getValue();
            if (newVal <= 0) {
                target.remove(entry.getKey());
            } else {
                target.put(entry.getKey(), newVal);
            }
        }
    }

    private static RecipeKind toKind(RecipeType<?> type) {
        if (type == RecipeType.SMELTING || type == RecipeType.BLASTING
            || type == RecipeType.SMOKING || type == RecipeType.CAMPFIRE_COOKING)
            return RecipeKind.SMELTING;
        if (type == RecipeType.STONECUTTING) return RecipeKind.STONECUTTING;
        if (type == RecipeType.SMITHING) return RecipeKind.SMITHING;
        return RecipeKind.CRAFTING;
    }

    // ── Phase 4: Find matching blocks ──

    record ItemWithValues(String itemId, Map<ElementType, Long> values, boolean isBlock) {}

    List<ItemWithValues> resolveOutputs() {
        Map<String, Map<ElementType, Long>> finalValues = new LinkedHashMap<>();
        // Prefer seed values over computed
        finalValues.putAll(knownValues);

        List<ItemWithValues> results = new ArrayList<>();
        for (var entry : finalValues.entrySet()) {
            String itemId = entry.getKey();
            Identifier rl = Identifier.tryParse(itemId);
            if (rl == null) continue;
            Item item = BuiltInRegistries.ITEM.getValue(rl);
            boolean isBlock = BuiltInRegistries.BLOCK.containsKey(rl);
            results.add(new ItemWithValues(itemId, entry.getValue(), isBlock));
        }
        return results;
    }

    // ── Phase 5: Write output ──

    int writeOutput(List<ItemWithValues> items) throws IOException {
        int written = 0;
        int skipped = 0;

        for (ItemWithValues iwv : items) {
            boolean isManual = manualItemIds.contains(iwv.itemId);
            if (iwv.isBlock && manualBlockIds.contains(iwv.itemId)) {
                isManual = true;
            }
            if (isManual && !force) {
                skipped++;
                continue;
            }

            if (!dryRun) {
                writeJson(iwv);
            }
            written++;
        }

        this.filesSkipped = skipped;
        return written;
    }

    private void writeJson(ItemWithValues iwv) throws IOException {
        JsonObject obj = new JsonObject();
        if (iwv.isBlock) {
            obj.addProperty("block", iwv.itemId);
        } else {
            obj.addProperty("item", iwv.itemId);
        }

        JsonObject cost = new JsonObject();
        for (var entry : iwv.values.entrySet()) {
            cost.addProperty(entry.getKey().getId(), entry.getValue());
        }
        obj.add("build_cost", cost);

        String safeName = iwv.itemId.replace(':', '_') + ".json";
        Path outFile = outputDir.resolve(safeName);
        Files.createDirectories(outputDir);

        String json = GSON.toJson(obj);
        Files.writeString(outFile, json);
    }

    // ── Phase 6: Trace root causes ──

    /**
     * For each unresolved item (in recipeIndex but not resolved), trace
     * backwards through its recipe ingredients to find the "root" items that
     * have neither a seed value nor a crafting recipe of their own.
     *
     * @return rootCause itemId → list of unresolved items blocked by it
     */
    Map<String, List<String>> traceRootCauses() {
        Set<String> unresolved = new LinkedHashSet<>(recipeIndex.keySet());
        unresolved.removeAll(knownValues.keySet());

        Map<String, List<String>> rootCauses = new LinkedHashMap<>();

        for (String itemId : unresolved) {
            Set<String> roots = new LinkedHashSet<>();
            traceBackwards(itemId, roots, new HashSet<>());
            for (String root : roots) {
                rootCauses.computeIfAbsent(root, k -> new ArrayList<>()).add(itemId);
            }
        }
        return rootCauses;
    }

    private void traceBackwards(String itemId, Set<String> roots, Set<String> visited) {
        if (!visited.add(itemId)) return;
        if (visited.size() > 200) return;

        List<RecipeNode> nodes = recipeIndex.get(itemId);
        if (nodes == null) {
            // No recipe — this is a root cause (need seed value)
            if (!knownValues.containsKey(itemId)) {
                roots.add(itemId);
            }
            return;
        }

        // This item has a recipe — trace into its unresolved ingredients
        for (RecipeNode node : nodes) {
            for (IngredientSlot slot : node.slots) {
                // Skip if any option in this slot already has a known value
                if (slot.itemOptions().stream().anyMatch(knownValues::containsKey)) continue;
                for (String ingId : slot.itemOptions()) {
                    if (!knownValues.containsKey(ingId)) {
                        traceBackwards(ingId, roots, visited);
                    }
                }
            }
        }
    }

    void writeRootCauses(Map<String, List<String>> rootCauses, Path filePath) throws IOException {
        if (rootCauses.isEmpty()) return;

        StringBuilder sb = new StringBuilder();
        sb.append("# Missing seed items — add these to element_seeds.json\n");
        sb.append("# Format: item_id  ←  number of items blocked\n");
        sb.append("# The blocked items are listed below each root cause.\n\n");

        // Sort by number of blocked items descending
        List<Map.Entry<String, List<String>>> sorted = new ArrayList<>(rootCauses.entrySet());
        sorted.sort((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()));

        for (var entry : sorted) {
            sb.append(entry.getKey())
              .append("  ← blocks ").append(entry.getValue().size()).append(" item(s)\n");
            for (String blocked : entry.getValue()) {
                sb.append("    ").append(blocked).append("\n");
            }
            sb.append("\n");
        }

        Files.createDirectories(filePath.getParent());
        Files.writeString(filePath, sb.toString());
        Log.info(TAG, "Root causes written to {} ({} missing seeds)", filePath, sorted.size());
    }

    // ── Orchestrator ──

    public GenerationReport run(Path manualDir, String seedJson) throws IOException {
        // Load seeds
        JsonObject seedRoot = JsonParser.parseString(seedJson).getAsJsonObject();
        loadSeeds(seedRoot);

        // Scan existing manual files
        scanManualFiles(manualDir);

        // Phase 1: collect
        collectRecipes();

        // Phase 3: iterate
        iterate();

        // Phase 4: resolve
        List<ItemWithValues> outputs = resolveOutputs();

        // Phase 5: write
        int written = writeOutput(outputs);

        // Phase 6: trace root causes
        Map<String, List<String>> rootCauses = traceRootCauses();
        Path rootCausesFile = outputDir.getParent().getParent().resolve("missing_seeds.txt");
        if (!dryRun) {
            writeRootCauses(rootCauses, rootCausesFile);
        }

        // Compute stats
        int resolved = knownValues.size() - seedValues.size();
        int unresolved = (int) recipeIndex.keySet().stream()
                .filter(id -> !knownValues.containsKey(id)).count();
        List<String> unresolvedSample = new ArrayList<>();
        for (var entry : recipeIndex.entrySet()) {
            if (!knownValues.containsKey(entry.getKey())) {
                if (unresolvedSample.size() < 20) {
                    unresolvedSample.add(entry.getKey());
                }
            }
        }

        return new GenerationReport(
            seedValues.size(),
            recipesProcessed,
            iterationsRequired,
            resolved,
            unresolved,
            written,
            filesSkipped,
            unresolvedSample,
            rootCauses
        );
    }
}

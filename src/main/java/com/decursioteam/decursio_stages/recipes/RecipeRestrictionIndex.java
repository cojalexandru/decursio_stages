package com.decursioteam.decursio_stages.recipes;

import com.decursioteam.decursio_stages.datagen.Restrictions;
import com.decursioteam.decursio_stages.restrictions.RecipeSelector;
import com.decursioteam.decursio_stages.utils.StageUtil;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.common.util.FakePlayer;

import javax.annotation.Nullable;
import java.util.*;

public final class RecipeRestrictionIndex {
    public static final RecipeRestrictionIndex EMPTY = new RecipeRestrictionIndex(List.of());

    public record Rule(String stage, boolean appliesToFakePlayers, Set<ResourceLocation> recipes) {}

    private record RuleDef(
            String stage,
            boolean appliesToFakePlayers,
            Set<ResourceLocation> exactIncludes,
            Set<String> modIncludes,
            List<TagKey<Item>> tagIncludes,
            Set<ResourceLocation> exactExceptions,
            Set<String> modExceptions,
            List<TagKey<Item>> tagExceptions,
            List<RecipeSelector> filteredIncludes, List<RecipeSelector> filteredExceptions
    ) {
        boolean hasDynamicIncludes() { return !modIncludes.isEmpty() || !tagIncludes.isEmpty(); }
        boolean hasDynamicExceptions() { return !modExceptions.isEmpty() || !tagExceptions.isEmpty(); }
        boolean needsOutputs() {
            return !tagIncludes.isEmpty() || !tagExceptions.isEmpty()
                    || filteredIncludes.stream().anyMatch(s -> s.output().isPresent())
                    || filteredExceptions.stream().anyMatch(s -> s.output().isPresent());
        }
    }

    private static final class Policy {
        private BitSet lockedRules = new BitSet();
        private final Object2IntOpenHashMap<ResourceLocation> counts = new Object2IntOpenHashMap<>();
        private Set<ResourceLocation> blocked = Set.of();
    }

    private final List<RuleDef> definitions;
    private final boolean needsOutputs;
    private volatile @Nullable Collection<RecipeHolder<?>> compiledRecipes;
    private List<Rule> rules = List.of();
    private Map<ResourceLocation, List<Rule>> byRecipe = Map.of();
    private final Map<ServerPlayer, Policy> policies = new WeakHashMap<>();

    public RecipeRestrictionIndex(Collection<Restrictions> definitions) {
        List<RuleDef> defs = new ArrayList<>();
        boolean anyOutputs = false;
        for (var definition : definitions) {
            var data = definition.getData();
            if (data.getRecipeList().isEmpty()) continue;

            Set<ResourceLocation> exactIn = new HashSet<>();
            Set<String> modIn = new HashSet<>();
            List<TagKey<Item>> tagIn = new ArrayList<>();
            for (RecipeSelector selector : data.getRecipeList()) {
                selector.recipe().ifPresent(exactIn::add);
                selector.mod().ifPresent(modIn::add);
                selector.tag().ifPresent(id -> tagIn.add(TagKey.create(Registries.ITEM, id)));
            }

            Set<ResourceLocation> exactEx = new HashSet<>();
            Set<String> modEx = new HashSet<>();
            List<TagKey<Item>> tagEx = new ArrayList<>();
            for (RecipeSelector selector : data.getRecipeExceptionList()) {
                selector.recipe().ifPresent(exactEx::add);
                selector.mod().ifPresent(modEx::add);
                selector.tag().ifPresent(id -> tagEx.add(TagKey.create(Registries.ITEM, id)));
            }

            RuleDef def = new RuleDef(
                    data.getStage(),
                    definition.getSettingsCodec().getApplyToFakePlayers(),
                    Set.copyOf(exactIn), Set.copyOf(modIn), List.copyOf(tagIn),
                    Set.copyOf(exactEx), Set.copyOf(modEx), List.copyOf(tagEx),
                    outputOrType(data.getRecipeList()), outputOrType(data.getRecipeExceptionList())
            );
            anyOutputs |= def.needsOutputs();
            defs.add(def);
        }
        this.definitions = List.copyOf(defs);
        this.needsOutputs = anyOutputs;
    }

    public static HolderLookup.Provider displayContext(MinecraftServer server) {
        return server.registryAccess();
    }

    public static List<ItemStack> outputs(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        ItemStack result = holder.value().getResultItem(registries);
        return result.isEmpty() ? List.of() : List.of(result);
    }

    private static List<RecipeSelector> outputOrType(List<RecipeSelector> selectors) {
        return selectors.stream().filter(s -> s.output().isPresent() || s.type().isPresent()).toList();
    }

    public static List<RecipeSelector> matchingSelectors(Collection<RecipeSelector> selectors, ResourceLocation id,
            @Nullable RecipeHolder<?> holder, @Nullable HolderLookup.Provider registries) {
        if (selectors.isEmpty()) return List.of();
        List<ItemStack> stacks = holder != null && registries != null ? outputs(holder, registries) : List.of();
        ResourceLocation type = holder == null ? null : BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType());
        List<RecipeSelector> matches = new ArrayList<>();
        for (RecipeSelector selector : selectors) {
            if (selector.matches(id, type, stacks)) matches.add(selector);
        }
        return matches;
    }

    public static boolean matchesAny(Collection<RecipeSelector> selectors, ResourceLocation id,
            @Nullable RecipeHolder<?> holder, @Nullable HolderLookup.Provider registries) {
        if (selectors.isEmpty()) return false;
        ResourceLocation type = holder == null ? null : BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType());
        List<ItemStack> stacks = null;
        for (RecipeSelector selector : selectors) {
            if (selector.tag().isPresent() || selector.output().isPresent()) {
                if (stacks == null) stacks = holder != null && registries != null ? outputs(holder, registries) : List.of();
                if (selector.matches(id, type, stacks)) return true;
            } else if (selector.matches(id, type, List.of())) {
                return true;
            }
        }
        return false;
    }

    private void ensureCompiled(MinecraftServer server) {
        if (definitions.isEmpty()) return;
        Collection<RecipeHolder<?>> allHolders = server.getRecipeManager().getRecipes();
        if (compiledRecipes == allHolders) return;
        synchronized (this) {
            allHolders = server.getRecipeManager().getRecipes();
            if (compiledRecipes == allHolders) return;
            Map<ResourceLocation, List<ItemStack>> cachedOutputs = Map.of();
            if (needsOutputs) {
                HolderLookup.Provider registries = displayContext(server);
                Map<ResourceLocation, List<ItemStack>> outputMap = new HashMap<>(allHolders.size());
                for (RecipeHolder<?> holder : allHolders) {
                    List<ItemStack> stacks = outputs(holder, registries);
                    if (!stacks.isEmpty()) outputMap.put(holder.id(), stacks);
                }
                cachedOutputs = outputMap;
            }

            List<Rule> resolvedRules = new ArrayList<>(definitions.size());
            Map<ResourceLocation, List<Rule>> index = new HashMap<>();
            for (RuleDef def : definitions) {
                Set<ResourceLocation> ids = new HashSet<>(def.exactIncludes);
                if (def.hasDynamicIncludes()) {
                    for (RecipeHolder<?> holder : allHolders) {
                        ResourceLocation id = holder.id();
                        if (def.modIncludes.contains(id.getNamespace())) {
                            ids.add(id);
                            continue;
                        }
                        if (!def.tagIncludes.isEmpty()) {
                            List<ItemStack> stacks = cachedOutputs.getOrDefault(id, List.of());
                            if (matchesAnyTag(stacks, def.tagIncludes)) ids.add(id);
                        }
                    }
                }
                if (!def.filteredIncludes.isEmpty() || !def.filteredExceptions.isEmpty()) {
                    for (RecipeHolder<?> holder : allHolders) {
                        ResourceLocation id = holder.id();
                        ResourceLocation type = BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType());
                        List<ItemStack> outputs = cachedOutputs.getOrDefault(id, List.of());
                        if (def.filteredIncludes.stream().anyMatch(s -> s.matches(id, type, outputs))) ids.add(id);
                        if (def.filteredExceptions.stream().anyMatch(s -> s.matches(id, type, outputs))) ids.remove(id);
                    }
                }
                ids.removeAll(def.exactExceptions);
                if (def.hasDynamicExceptions() && !ids.isEmpty()) {
                    Map<ResourceLocation, List<ItemStack>> outputsRef = cachedOutputs;
                    ids.removeIf(id -> {
                        if (def.modExceptions.contains(id.getNamespace())) return true;
                        if (!def.tagExceptions.isEmpty()) {
                            return matchesAnyTag(outputsRef.getOrDefault(id, List.of()), def.tagExceptions);
                        }
                        return false;
                    });
                }

                Rule rule = new Rule(def.stage, def.appliesToFakePlayers, Set.copyOf(ids));
                resolvedRules.add(rule);
                for (ResourceLocation id : rule.recipes) {
                    index.computeIfAbsent(id, ignored -> new ArrayList<>()).add(rule);
                }
            }
            index.replaceAll((id, matches) -> List.copyOf(matches));
            this.rules = List.copyOf(resolvedRules);
            this.byRecipe = Collections.unmodifiableMap(index);
            this.policies.clear();
            this.compiledRecipes = allHolders;
        }
    }

    private static boolean matchesAnyTag(List<ItemStack> stacks, List<TagKey<Item>> tags) {
        if (stacks.isEmpty() || tags.isEmpty()) return false;
        for (ItemStack stack : stacks) {
            for (TagKey<Item> tag : tags) {
                if (stack.is(tag)) return true;
            }
        }
        return false;
    }

    public List<Rule> rulesFor(MinecraftServer server, ResourceLocation id) {
        if (definitions.isEmpty()) return List.of();
        ensureCompiled(server);
        return byRecipe.getOrDefault(id, List.of());
    }

    public boolean blocked(ServerPlayer player, ResourceLocation id) {
        boolean fake = player instanceof FakePlayer;
        for (var rule : rulesFor(player.server, id)) {
            if ((!fake || rule.appliesToFakePlayers) && !StageUtil.hasStage(player, rule.stage)) return true;
        }
        return false;
    }

    public Set<ResourceLocation> policy(ServerPlayer player) {
        if (definitions.isEmpty()) return Set.of();
        ensureCompiled(player.server);
        if (rules.isEmpty()) return Set.of();
        var policy = evaluate(player);
        if (policy.blocked == null) policy.blocked = Set.copyOf(policy.counts.keySet());
        return policy.blocked;
    }

    public Set<ResourceLocation> snapshot(ServerPlayer player) {
        if (definitions.isEmpty()) return new HashSet<>();
        ensureCompiled(player.server);
        return rules.isEmpty() ? new HashSet<>() : new HashSet<>(evaluate(player).counts.keySet());
    }

    private Policy evaluate(ServerPlayer player) {
        boolean fake = player instanceof FakePlayer;
        BitSet locked = new BitSet(rules.size());
        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            if ((!fake || rule.appliesToFakePlayers) && !StageUtil.hasStage(player, rule.stage)) locked.set(i);
        }
        var policy = policies.computeIfAbsent(player, ignored -> new Policy());
        if (policy.lockedRules.equals(locked)) return policy;
        BitSet changed = (BitSet) policy.lockedRules.clone();
        changed.xor(locked);
        boolean membershipChanged = false;
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
            int delta = locked.get(i) ? 1 : -1;
            for (var id : rules.get(i).recipes) {
                int before = policy.counts.getInt(id), after = before + delta;
                if (after == 0) policy.counts.removeInt(id);
                else policy.counts.put(id, after);
                membershipChanged |= before == 0 || after == 0;
            }
        }
        policy.lockedRules = locked;
        if (membershipChanged && (policy.blocked == null || !policy.counts.keySet().equals(policy.blocked))) policy.blocked = null;
        return policy;
    }

    public void forget(ServerPlayer player) { policies.remove(player); }
    public void clearPlayers() { policies.clear(); }
}

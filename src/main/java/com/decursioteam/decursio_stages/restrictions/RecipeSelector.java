package com.decursioteam.decursio_stages.restrictions;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;

public record RecipeSelector(Optional<ResourceLocation> recipe, Optional<String> mod, Optional<ResourceLocation> tag,
        Optional<ResourceLocation> output, Optional<ResourceLocation> type) {
    private static DataResult<RecipeSelector> validate(RecipeSelector selector) {
        int count = (selector.recipe.isPresent() ? 1 : 0)
                + (selector.mod.isPresent() ? 1 : 0)
                + (selector.tag.isPresent() ? 1 : 0);
        if (selector.output.isPresent() || selector.type.isPresent()) count++;
        if (count != 1) return DataResult.error(() -> "Recipe selector requires one of recipe, mod, tag, or an output/type filter");
        if (selector.mod.isPresent() && !selector.mod.get().matches("[a-z0-9_.-]+"))
            return DataResult.error(() -> "Invalid mod namespace: " + selector.mod.get());
        return DataResult.success(selector);
    }

    private static final Codec<RecipeSelector> OBJECT_CODEC = RecordCodecBuilder.<RecipeSelector>create(instance -> instance.group(
            ResourceLocation.CODEC.optionalFieldOf("recipe").forGetter(RecipeSelector::recipe),
            Codec.STRING.optionalFieldOf("mod").forGetter(RecipeSelector::mod),
            ResourceLocation.CODEC.optionalFieldOf("tag").forGetter(RecipeSelector::tag),
            ResourceLocation.CODEC.optionalFieldOf("output").forGetter(RecipeSelector::output),
            ResourceLocation.CODEC.optionalFieldOf("type").forGetter(RecipeSelector::type)
    ).apply(instance, RecipeSelector::new)).flatXmap(RecipeSelector::validate, RecipeSelector::validate);

    public static final Codec<RecipeSelector> CODEC = Codec.either(ResourceLocation.CODEC, OBJECT_CODEC).xmap(
            either -> either.map(RecipeSelector::ofRecipe, selector -> selector),
            selector -> selector.recipe.isPresent() && selector.mod.isEmpty() && selector.tag.isEmpty()
                    ? Either.left(selector.recipe.get()) : Either.right(selector)
    );

    public RecipeSelector(Optional<ResourceLocation> recipe, Optional<String> mod, Optional<ResourceLocation> tag) {
        this(recipe, mod, tag, Optional.empty(), Optional.empty());
    }

    public boolean matches(ResourceLocation id, List<ItemStack> outputs) {
        return matches(id, null, outputs);
    }

    public static RecipeSelector ofRecipe(ResourceLocation id) {
        return new RecipeSelector(Optional.of(id), Optional.empty(), Optional.empty());
    }

    public static RecipeSelector ofMod(String mod) {
        return new RecipeSelector(Optional.empty(), Optional.of(mod), Optional.empty());
    }

    public static RecipeSelector ofTag(ResourceLocation tag) {
        return new RecipeSelector(Optional.empty(), Optional.empty(), Optional.of(tag));
    }

    public String describe() {
        if (recipe.isPresent()) return recipe.get().toString();
        if (mod.isPresent()) return "@" + mod.get();
        if (tag.isPresent()) return "#" + tag.get();
        return output.map(id -> "output=" + id).orElse("")
                + (output.isPresent() && type.isPresent() ? ", " : "") + type.map(id -> "type=" + id).orElse("");
    }

    public boolean matches(ResourceLocation id, ResourceLocation recipeType, List<ItemStack> outputs) {
        if (recipe.isPresent()) return recipe.get().equals(id);
        if (mod.isPresent()) return mod.get().equals(id.getNamespace());
        if (tag.isPresent()) {
            TagKey<Item> key = TagKey.create(Registries.ITEM, tag.get());
            for (ItemStack stack : outputs) if (stack.is(key)) return true;
            return false;
        }
        if (type.isPresent() && !type.get().equals(recipeType)) return false;
        if (output.isEmpty()) return type.isPresent();
        for (ItemStack stack : outputs) {
            if (output.get().equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) return true;
        }
        return false;
    }
}

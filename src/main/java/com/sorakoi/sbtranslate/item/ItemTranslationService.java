package com.sorakoi.sbtranslate.item;
import com.sorakoi.sbtranslate.Sapphire;
import com.sorakoi.sbtranslate.DisplayTranslationHooks;
import com.sorakoi.sbtranslate.collection.UntranslatedCollector.Observation;
import com.sorakoi.sbtranslate.translation.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.*;
import net.minecraft.network.chat.contents.PlainTextContents;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import java.util.*;
import java.util.function.IntPredicate;

public final class ItemTranslationService {
    public static String id(ItemStack stack) { return Sapphire.NEU.resolve(ItemIdResolver.resolve(stack).variantId()); }
    public static Component name(ItemStack stack, Component original) {
        var title=currentMenuTitle(stack);
        if(!Minecraft.getInstance().isSameThread())return name(stack,original,title);
        var data=stack.get(DataComponents.CUSTOM_DATA);
        boolean gui=Sapphire.active("gui"),items=Sapphire.active("item");
        if(!items && (!gui || title==null))return original;
        var hit=selected;
        if(hit!=null && hit.data==data && Objects.equals(hit.title,title) && hit.items==items
                && hit.gui==gui && hit.bilingual==Sapphire.CONFIG.showOriginal && hit.input.equals(original))
            return hit.output==null?original:snapshot(hit.output);
        var translated=name(stack,original,title);
        var input=snapshot(original);
        var output=translated==original?null:snapshot(translated);
        if(input!=null && (translated==original || output!=null))
            selected=new Selected(data,title,items,gui,Sapphire.CONFIG.showOriginal,input,output);
        return translated;
    }
    private static Component name(ItemStack stack, Component original,String menuTitle) {
        var identity=ItemIdResolver.resolve(stack);
        return name(original,menuTitle,Sapphire.NEU.resolve(identity.variantId()),"ENCHANTED_BOOK".equals(identity.skyblockId()));
    }
    private static Component name(Component original,String menuTitle,String id,boolean book) {
        if(Sapphire.active("gui")) {
            var menu=GuiTranslationEngine.menu(menuTitle,Sapphire.TRANSLATIONS);
            var translated=GuiTranslationEngine.button(original,menu);
            if(translated!=original)return Sapphire.originalMode(translated,original);
        }
        if (!Sapphire.active("item")) return communityName(original,original,menuTitle);
        var entry=Sapphire.TRANSLATIONS.item(id);
        if (entry==null && book)
            return Sapphire.originalMode(TextTranslationEngine.translate(original,text->Sapphire.TRANSLATIONS.match("item",id,text)),original);
        var neu=Sapphire.NEU.get(id); String english=neu!=null ? neu.name() : entry!=null ? entry.originalName() : "";
        var translated=TextTranslationEngine.itemName(original,english,entry==null ? "" : entry.name(),Sapphire.TRANSLATIONS::reforge,entry==null ? Map.of() : entry.styleMappings(),Sapphire.TRANSLATIONS.scope("name-modifiers"));
        return communityName(original,translated,menuTitle);
    }
    private static Component communityName(Component original,Component translated,String menuTitle) {
        if(translated==original && Sapphire.active("gui") && GuiTranslationEngine.menu(menuTitle,Sapphire.TRANSLATIONS)!=null)
            translated=CommunityTranslationEngine.translate(original,"tooltip",Sapphire.TRANSLATIONS);
        return Sapphire.originalMode(translated,original);
    }
    public static void tooltip(ItemStack stack, List<Component> lines) {
        tooltip(stack,lines,InputConstants::isKeyDown);
    }
    /** Read keys for each tooltip; no sticky mode or changes to the underlying stack. */
    public static void tooltip(ItemStack stack, List<Component> lines, IntPredicate keyDown) {
        tooltip(stack,lines,keyDown,currentMenuTitle(stack));
    }
    // Client thread only. Keep a few alternating tooltips, never an ItemStack or
    // mutable server component. Other mods may edit both input and output.
    private record Context(String id,boolean book,String title,boolean gui,boolean items,
                           boolean lore,boolean bilingual,int width) {}
    private record Tooltip(Context context,List<Component> input,List<Component> output,int[] originals) {
        void restore(List<Component> lines) {
            var result=new ArrayList<Component>(output.size());
            for(int i=0;i<originals.length;i++)
                result.add(originals[i]<0?snapshot(output.get(i)):lines.get(originals[i]));
            if(lines.size()==result.size())Collections.copy(lines,result);
            else {lines.clear();lines.addAll(result);}
        }
    }
    private record Selected(net.minecraft.world.item.component.CustomData data,String title,boolean items,
                            boolean gui,boolean bilingual,Component input,Component output) {}
    private static Selected selected;
    private static final List<Tooltip> recent=new ArrayList<>(12);
    public static void invalidate(){recent.clear();selected=null;}
    private static Component snapshot(Component line) {
        if(line.getStyle().getHoverEvent()!=null)return null;
        MutableComponent copy;
        if(line.getContents() instanceof PlainTextContents)copy=line.plainCopy();
        else if(line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text) {
            // Vanilla durability and attribute lines often accompany literal lore.
            // Detach component arguments too, so later mutations cause a miss.
            Object[] args=text.getArgs().clone();
            for(int i=0;i<args.length;i++) {
                if(args[i] instanceof Component arg) {
                    args[i]=snapshot(arg);
                    if(args[i]==null)return null;
                } else if(!(args[i] instanceof String || args[i] instanceof Boolean ||
                    args[i] instanceof Integer || args[i] instanceof Long || args[i] instanceof Double ||
                    args[i] instanceof Float))return null;
            }
            copy=Component.translatableWithFallback(text.getKey(),text.getFallback(),args);
        } else return null;
        copy.setStyle(line.getStyle());
        for(var child:line.getSiblings()){
            var saved=snapshot(child);
            if(saved==null)return null;
            copy.append(saved);
        }
        return copy;
    }
    private static List<Component> snapshot(List<Component> lines) {
        if(lines.size()>128)return null;
        var copy=new ArrayList<Component>(lines.size());
        for(var line:lines){
            var saved=snapshot(line);
            if(saved==null)return null;
            copy.add(saved);
        }
        return copy;
    }
    public static void tooltip(ItemStack stack,List<Component> lines,IntPredicate keyDown,String menuTitle) {
        if(lines.isEmpty() || keyDown.test(com.mojang.blaze3d.platform.InputConstants.KEY_LCONTROL) || keyDown.test(com.mojang.blaze3d.platform.InputConstants.KEY_RCONTROL))return;
        boolean itemRules=Sapphire.active("item"),gui=Sapphire.active("gui");
        if(!itemRules && (!gui || menuTitle==null))return;
        var identity=ItemIdResolver.resolve(stack);
        String id=Sapphire.NEU.resolve(identity.variantId());
        boolean book="ENCHANTED_BOOK".equals(identity.skyblockId());
        var client=Minecraft.getInstance();
        var context=new Context(id,book,menuTitle,gui,itemRules,Sapphire.CONFIG.lore,Sapphire.CONFIG.showOriginal,
            client==null?0:client.getWindow().getGuiScaledWidth());
        // Background indexers still receive full translations. Only the client thread
        // can reuse display snapshots, so a search cannot evict the hovered item.
        boolean cacheable=client!=null && client.isSameThread() && !Sapphire.canCollect() && !Sapphire.CONFIG.debug;
        if(cacheable)for(int i=0;i<recent.size();i++){
            var cached=recent.get(i);
            if(cached.context.equals(context) && cached.input.equals(lines)){
                if(i>0)recent.addFirst(recent.remove(i));
                cached.restore(lines);
                return;
            }
        }
        var menu=gui ? GuiTranslationEngine.menu(menuTitle,Sapphire.TRANSLATIONS) : null;
        if(!itemRules && menu==null)return;
        var input=cacheable?snapshot(lines):null;
        var positions=input==null?null:new IdentityHashMap<Component,Integer>();
        if(input!=null)for(int i=0;i<lines.size();i++)positions.put(lines.get(i),i);
        Component before=lines.getFirst(), after=name(before,menuTitle,id,book); lines.set(0,after);
        var tooltipMenu=GuiTranslationEngine.tooltipContext(menu,before,Sapphire.TRANSLATIONS);
        List<String> missing=new ArrayList<>(); boolean changed=after!=before;
        if (itemRules && Sapphire.CONFIG.lore || menu!=null) {
            var result=LoreTranslationEngine.translate(List.copyOf(lines.subList(1,lines.size())),Sapphire.TRANSLATIONS,id,ItemTranslationService::wrap,Sapphire.CONFIG.showOriginal,book,itemRules && Sapphire.CONFIG.lore,GuiTranslationEngine.tooltipRules(tooltipMenu,before,Sapphire.TRANSLATIONS),line->GuiTranslationEngine.detailLine(line,tooltipMenu,Sapphire.TRANSLATIONS),line->menu==null?line:CommunityTranslationEngine.translate(line,"tooltip",Sapphire.TRANSLATIONS),line->menu==null?List.of():Sapphire.TRANSLATIONS.community().candidates("tooltip",TranslationManager.plain(line.getString())));
            lines.subList(1,lines.size()).clear(); lines.addAll(result.lines());
            changed |= result.changed(); missing.addAll(result.missing());
        } else {
            for (int i=1;i<lines.size();i++) if (!lines.get(i).getString().isBlank()) missing.add(TranslationManager.plain(lines.get(i).getString()));
        }
        if(input!=null) {
            var output=snapshot(lines);
            if(output!=null) {
                int[] originals=lines.stream().mapToInt(line->positions.getOrDefault(line,-1)).toArray();
                if(recent.size()==12)recent.removeLast();
                recent.addFirst(new Tooltip(context,input,output,originals));
            }
        }
        collect(stack,before,after!=before,missing,changed);
        com.sorakoi.sbtranslate.client.Diagnostics.item(id,changed,missing.size());
    }
    private static String currentMenuTitle(ItemStack stack) {
        var client=Minecraft.getInstance();var screen=client.gui.screen();
        if(!(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container) || client.player==null)return null;
        // A player's own inventory remains an inventory even while an auction
        // screen is open. Only server-container slots receive menu rules.
        for(var slot:container.getMenu().slots)
            if(slot.container!=client.player.getInventory() && slot.getItem()==stack)return screen.getTitle().getString();
        return null;
    }
    private static boolean isEnchantedBook(ItemStack stack) {
        return "ENCHANTED_BOOK".equals(ItemIdResolver.resolve(stack).skyblockId());
    }
    private static List<Component> wrap(Component translated,List<Component> originals) {
        var client=net.minecraft.client.Minecraft.getInstance(); var font=client.font;
        int width=Math.max(120,Math.min(320,originals.stream().mapToInt(font::width).max().orElse(240)));
        width=Math.min(width,Math.max(40,client.getWindow().getGuiScaledWidth()-24));
        List<Component> result=new ArrayList<>();
        for (FormattedText line : font.getSplitter().splitLines(translated,width,Style.EMPTY)) {
            MutableComponent component=Component.empty();
            line.visit((style,text) -> { component.append(Component.literal(text).setStyle(style)); return Optional.empty(); },Style.EMPTY);
            result.add(component);
        }
        return result;
    }
    public static void collectStack(ItemStack stack) {
        if(stack.isEmpty() || !Sapphire.canCollect()) return;
        Component name=stack.getHoverName(); String resolvedId=id(stack);
        var result=LoreTranslationEngine.translate(stack.getOrDefault(DataComponents.LORE,ItemLore.EMPTY).lines(),Sapphire.TRANSLATIONS,resolvedId,(text,originals)->List.of(text),false,isEnchantedBook(stack));
        boolean named=name(stack,name)!=name; collect(stack,name,named,result.missing(),result.changed()||named);
    }
    private static void collect(ItemStack stack,Component name,boolean named,List<String> missing,boolean changed) {
        if(!Sapphire.canCollect()) return;
        var identity=ItemIdResolver.resolve(stack); String id=Sapphire.NEU.resolve(identity.variantId()); var neu=Sapphire.NEU.get(id);
        // Never persist arbitrary custom item text. NEU reference text and reviewed numeric rules are safe sources.
        List<String> safe=missing.stream().filter(s -> (neu!=null && neu.lore().contains(s)) || Sapphire.POLICY.allows("item",s)).limit(64).toList();
        String original=neu!=null ? neu.name() : "";
        List<String> toSave=new ArrayList<>(safe); if(!named && !original.isBlank()) toSave.addFirst(original);
        if(toSave.isEmpty()) return;
        Sapphire.COLLECTOR.observe(new Observation("item",Sapphire.itemContext(),id,identity.skyblockId(),original,toSave,changed),true,true);
    }
}

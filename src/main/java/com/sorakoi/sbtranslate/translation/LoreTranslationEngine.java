package com.sorakoi.sbtranslate.translation;

import net.minecraft.network.chat.*;
import java.util.*;
import java.util.function.BiFunction;

/** Builds display-only components. Source lines and item components are never mutated. */
public final class LoreTranslationEngine {
    public record Result(List<Component> lines, List<String> missing, boolean changed) {}

    public static Result translate(List<Component> source, TranslationManager manager, String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap, boolean showOriginal) {
        return translate(source,manager,id,wrap,showOriginal,false);
    }
    public static Result translate(List<Component> source, TranslationManager manager, String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap, boolean showOriginal, boolean bookTooltip) {
        return translate(source,manager,id,wrap,showOriginal,bookTooltip,true,List.of());
    }
    public static Result translate(List<Component> source, TranslationManager manager, String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap, boolean showOriginal, boolean bookTooltip,
                                   boolean itemRules,List<TranslationManager.Paragraph> contextRules) {
        return translate(source,manager,id,wrap,showOriginal,bookTooltip,itemRules,contextRules,s->s);
    }
    public static Result translate(List<Component> source,TranslationManager manager,String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap,boolean showOriginal,boolean bookTooltip,
                                   boolean itemRules,List<TranslationManager.Paragraph> contextRules,java.util.function.UnaryOperator<Component> contextLine) {
        return translate(source,manager,id,wrap,showOriginal,bookTooltip,itemRules,contextRules,contextLine,s->s);
    }
    public static Result translate(List<Component> source,TranslationManager manager,String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap,boolean showOriginal,boolean bookTooltip,
                                   boolean itemRules,List<TranslationManager.Paragraph> contextRules,java.util.function.UnaryOperator<Component> contextLine,
                                   java.util.function.UnaryOperator<Component> fallbackLine) {
        return translate(source,manager,id,wrap,showOriginal,bookTooltip,itemRules,contextRules,contextLine,fallbackLine,line->List.of());
    }
    public static Result translate(List<Component> source,TranslationManager manager,String id,
                                   BiFunction<Component,List<Component>,List<Component>> wrap,boolean showOriginal,boolean bookTooltip,
                                   boolean itemRules,List<TranslationManager.Paragraph> contextRules,java.util.function.UnaryOperator<Component> contextLine,
                                   java.util.function.UnaryOperator<Component> fallbackLine,
                                   java.util.function.Function<Component,List<TranslationManager.Paragraph>> fallbackParagraphs) {
        var item = manager.item(id);
        boolean book = bookTooltip || item != null && item.originalName().equals("Enchanted Book");
        TranslationManager.ItemEntry enchantment=null;
        TranslationManager.ItemEntry heldItem=null;
        List<Component> result = new ArrayList<>(); List<String> missing = new ArrayList<>(); boolean changed=false;
        boolean rune=id!=null && id.matches("[A-Z0-9_]+_RUNE;[1-3]");
        for (int index=0;index<source.size();) {
            Component enchantLine = source.get(index);
            String plain=TranslationManager.plain(enchantLine.getString());
            if(itemRules && plain.startsWith("Held Item: ")) {
                heldItem=manager.petItem(plain.substring(11));
                if(heldItem!=null) {
                    String label=manager.scope("tooltip-labels").getOrDefault("Held Item","Held Item");
                    var pieces=List.of(new TranslationManager.Piece(label+": ",0,11,false),new TranslationManager.Piece(heldItem.name(),11,plain.length(),false));
                    result.add(TextTranslationEngine.structured(enchantLine,pieces));
                    if(showOriginal)result.add(enchantLine);index++;changed=true;continue;
                }
            } else if(plain.isBlank())heldItem=null;
            Component contextual=contextLine.apply(enchantLine);
            if(contextual!=enchantLine) {
                result.addAll(wrap.apply(contextual,List.of(enchantLine)));
                if(showOriginal)result.add(enchantLine);
                index++;changed=true;continue;
            }
            var header = EnchantmentTranslationEngine.header(enchantLine.getString());
            var headerBook=header==null?null:manager.enchantmentBook(header);
            if(headerBook!=null)enchantment=headerBook;
            else if(enchantLine.getString().isBlank())enchantment=null;
            if (book && headerBook != null) item = headerBook;
            Component enchants = EnchantmentTranslationEngine.translate(enchantLine,manager::enchantment);
            if (itemRules && enchants != enchantLine) {
                result.add(enchants);
                if (showOriginal) result.add(enchantLine);
                index++; changed=true; continue;
            }
            boolean matched=false;
            String first=plain.strip();
            var candidates=new ArrayList<TranslationManager.Paragraph>();
            addCandidates(candidates,contextRules,first);
            if(itemRules)addCandidates(candidates,manager.tooltipParagraphs(),first);
            if(itemRules && heldItem!=null)addCandidates(candidates,heldItem.paragraphs(),first);
            if(itemRules && enchantment!=null && enchantment!=item)for(var p:enchantment.paragraphs()) {
                var styles=p.styleMappings()==null?enchantment.styleMappings():p.styleMappings();
                candidates.add(new TranslationManager.Paragraph(p.source(),p.translation(),p.template(),styles,p.userEdited()));
                // NEU book descriptions omit a final period that live equipped
                // items include. Keep the book rule and add just that variant.
                if(!p.template().source.endsWith(".") && !p.template().source.endsWith("!") && !p.template().source.endsWith(":")) {
                    var lines=new ArrayList<>(p.source());lines.set(lines.size()-1,lines.getLast()+".");
                    String target=p.translation().endsWith(".")?p.translation():p.translation()+".";
                    candidates.add(new TranslationManager.Paragraph(lines,target,new TranslationManager.Template(String.join(" ",lines),target),styles,p.userEdited()));
                }
            }
            if(itemRules && item!=null)addCandidates(candidates,item.paragraphs(),first);
            addCandidates(candidates,fallbackParagraphs.apply(enchantLine),first);
            // Rune dictionaries combine their level requirement and applicable
            // equipment type. Keep that paragraph ahead of the shared level line.
            // Other gear retains the reviewed shared reforge/upgrade overrides.
            if(rune)
                candidates.sort(Comparator.comparingInt((TranslationManager.Paragraph p)->p.source().size()).reversed());
            // A saved in-game edit must take precedence over the bundled shared
            // tooltip wording for the same source paragraph.
            candidates.sort(Comparator.comparing(TranslationManager.Paragraph::userEdited).reversed());
            var window=new Window(source,index);
            for (var paragraph : candidates) {
                if(!paragraph.lead().accepts(first))continue;
                // Product-name identity templates are single structured GUI rows.
                // contextLine handles them; joining can swallow category rows.
                if(paragraph.template().variables.contains("name")
                        && paragraph.template().source.equals(paragraph.template().target) && contextRules.contains(paragraph))continue;
                var found=paragraph(window,paragraph,item==null?Map.of():item.styleMappings());
                if(found==null)continue;
                int count=found.count();
                var originals=source.subList(index,index+count);
                result.addAll(wrap.apply(found.text(),originals));
                if (showOriginal) result.addAll(originals);
                index+=count; matched=true; changed=true; break;
            }
            if (matched) continue;
            Component line=source.get(index++);
            Component translated=itemRules ? TextTranslationEngine.translate(line,text -> manager.match("item",id,text)) : line;
            if(itemRules && translated==line && heldItem!=null) {
                var held=heldItem;
                translated=TextTranslationEngine.translate(line,text->{String value=held.lore().get(text);return value==null?null:TranslationManager.replacement("pet-item",text,value);});
            }
            if(itemRules && translated==line)translated=TooltipTranslationEngine.translate(line,manager);
            if(translated==line) {
                translated=fallbackLine.apply(line);
                if(translated==line)result.add(line);else result.addAll(wrap.apply(translated,List.of(line)));
            } else result.add(translated);
            if (translated != line) { changed=true; if (showOriginal) result.add(line); }
            else if (!TranslationManager.plain(line.getString()).isBlank()) missing.add(TranslationManager.plain(line.getString()));
        }
        return new Result(List.copyOf(result),List.copyOf(missing),changed);
    }
    private record ParagraphResult(Component text,int count) {}
    private static void addCandidates(List<TranslationManager.Paragraph> out,List<TranslationManager.Paragraph> rules,String first) {
        if(!first.isEmpty())for(var rule:TranslationManager.Paragraphs.candidates(rules,first))if(rule.template().canStart(first) && rule.lead().accepts(first))out.add(rule);
    }

    // All rules at one position see the same 1..16 line windows. Build plain
    // text lazily, and only copy styled components after a template matches.
    private static final class Window {
        final List<Component> lines;
        final int index;
        final List<String> texts=new ArrayList<>();
        boolean ended;
        Window(List<Component> lines,int index){this.lines=lines;this.index=index;}
        String text(int count) {
            if(count<=texts.size())return texts.get(count-1);
            if(ended || index+count>lines.size())return null;
            String line=TranslationManager.plain(lines.get(index+count-1).getString());
            if(line.isBlank()){ended=true;return null;}
            String joined=count==1?line:texts.getLast()+" "+line;
            if(joined.length()>2048){ended=true;return null;}
            texts.add(joined);
            return joined;
        }
        MutableComponent styled(int count) {
            MutableComponent combined=Component.empty();
            for(int i=0;i<count;i++){
                if(i>0)combined.append(" ");
                combined.append(lines.get(index+i).copy());
            }
            return combined;
        }
    }
    private static ParagraphResult paragraph(Window window,TranslationManager.Paragraph paragraph,Map<String,String> fallback) {
        for(int count=1;count<=16;count++) {
            String plain=window.text(count);
            if(plain==null)break;
            var match=paragraph.template().apply(plain);
            if(match==null) {
                String trimmed=plain.strip();
                if(paragraph.template().variables.isEmpty() && !paragraph.template().source.startsWith(trimmed)
                        && !paragraph.template().source.startsWith(plain))break;
                if(!plain.equals(trimmed) && paragraph.template().apply(trimmed)!=null) {
                    var combined=window.styled(count);
                    var padded=TextTranslationEngine.padded(combined,inner->{
                        var innerMatch=paragraph.template().apply(TranslationManager.plain(inner.getString()));
                        return innerMatch==null?inner:TextTranslationEngine.apply(inner,new TranslationManager.Match(innerMatch.rule(),innerMatch.pieces(),paragraph.styleMappings()==null?fallback:paragraph.styleMappings()));
                    });
                    if(padded!=combined)return new ParagraphResult(padded,count);
                }
                continue;
            }
            var combined=window.styled(count);
            var translated=TextTranslationEngine.apply(combined,new TranslationManager.Match(match.rule(),match.pieces(),paragraph.styleMappings()==null?fallback:paragraph.styleMappings()));
            if(translated!=combined)return new ParagraphResult(translated,count);
        }
        return null;
    }
}

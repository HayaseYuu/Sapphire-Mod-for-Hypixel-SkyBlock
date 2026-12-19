package com.sorakoi.sbtranslate.translation;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import java.util.*;

/** Scoped HUD fields; never used for player chat or inventory descriptions. */
public final class HudTranslationEngine {
    private record Part(String text,Style style,int children) {}
    private record Key(String scope,List<Part> parts) {}
    static final class Cache extends LinkedHashMap<Key,Optional<Component>> {
        Cache(){super(128,0.75f,true);}
        @Override protected boolean removeEldestEntry(Map.Entry<Key,Optional<Component>> eldest){
            return size()>256;
        }
    }

    // Never retain mutable server components. Dynamic contents and hover payloads
    // can change independently of the visible text, so bypass caching for them.
    private static boolean snapshot(Component node,List<Part> parts) {
        if(parts.size()>=64 || !(node.getContents() instanceof PlainTextContents literal)
            || literal.text().length()>512 || node.getStyle().getHoverEvent()!=null)return false;
        parts.add(new Part(literal.text(),node.getStyle(),node.getSiblings().size()));
        for(var child:node.getSiblings())if(!snapshot(child,parts))return false;
        return true;
    }
    private static Component detached(Component node) {
        var copy=node.plainCopy().setStyle(node.getStyle());
        for(var child:node.getSiblings())copy.append(detached(child));
        return copy;
    }
    public static Component translate(Component source,String scope,TranslationManager manager) {
        var parts=new ArrayList<Part>();
        if(!snapshot(source,parts))return translateUncached(source,scope,manager);
        var key=new Key(scope,parts);
        synchronized(manager) {
            var hit=manager.hudCache.get(key);
            if(hit!=null)return hit.isEmpty()?source:detached(hit.get());
            Component result=translateUncached(source,scope,manager);
            manager.hudCache.put(key,result==source?Optional.empty():Optional.of(detached(result)));
            return result;
        }
    }
    private static Component translateUncached(Component source,String scope,TranslationManager manager) {
        Component display=TextTranslationEngine.resolvedDisplay(source);
        Component result=TextTranslationEngine.lines(display,line->{
            Component clean=TextTranslationEngine.cleanHud(line);
            Component translated=TextTranslationEngine.padded(clean,inner->field(inner,scope,manager));
            return translated==clean?line:translated;
        });
        return result==display?source:result;
    }
    private static Component field(Component source,String scope,TranslationManager manager) {
        Component translated=SystemTranslationEngine.translate(source,scope,manager);
        if(translated!=source)return translated;
        translated=scope.equals("scoreboard")?SidebarTranslationEngine.line(source,manager):SidebarTranslationEngine.location(source,manager);
        if(translated!=source)return translated;
        String text=TranslationManager.plain(source.getString());
        String exact=manager.scope(scope).get(text);
        if(exact!=null)return TextTranslationEngine.rangeReplacement(source,0,text.length(),exact);
        // Only reviewed field labels at the start of a full row qualify. Copy the
        // complete value so icons, profile/player/NPC names and numbers survive.
        for(var entry:manager.scope(scope).entrySet())if(entry.getKey().endsWith(":") && text.startsWith(entry.getKey()+" "))
            return TextTranslationEngine.rangeReplacement(source,0,entry.getKey().length(),entry.getValue());
        return scope.equals("scoreboard")?TextTranslationEngine.translate(source,s->manager.match(scope,null,s)):source;
    }
}

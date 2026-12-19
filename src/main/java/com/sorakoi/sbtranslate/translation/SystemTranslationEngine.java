package com.sorakoi.sbtranslate.translation;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.network.chat.Component;

/** Full, scoped server-message templates; player names and numbers remain original spans. */
public final class SystemTranslationEngine {
    public record Rule(Set<String> scopes,TranslationManager.Template template,Map<String,String> styles,
                       String prefix,String suffix,String required) {
        public Rule(Set<String> scopes,TranslationManager.Template template,Map<String,String> styles) {
            this(scopes,template,styles,TranslationManager.VARIABLE.split(template.source,-1));
        }
        private Rule(Set<String> scopes,TranslationManager.Template template,Map<String,String> styles,String[] literals) {
            this(scopes,template,styles,literals[0],literals[literals.length-1],
                Arrays.stream(literals).max(Comparator.comparingInt(String::length)).orElse(""));
        }
        boolean accepts(String text) {
            if(template.variables.isEmpty())return text.equals(prefix);
            if(!text.startsWith(prefix) || !text.endsWith(suffix))return false;
            if(required.equals(prefix) || required.equals(suffix))return true;
            // Avoid allocating regex matchers for unrelated variable-first messages.
            for(int i=0;i<=text.length()-required.length();i++)
                if(text.startsWith(required,i))return true;
            return false;
        }
    }
    /** Each rule must contain a literal fragment. Index a rare three-character
     * window of that fragment; collisions only add candidates. Original list
     * positions preserve precedence even for overlapping or tied templates. */
    static final class Index {
        private static final int SIZE=4096;
        final List<Rule> rules;
        private final int[][] buckets;
        private final BitSet unconditional=new BitSet();
        private static int window(String s,int i) {
            return (s.charAt(i)*961+s.charAt(i+1)*31+s.charAt(i+2)) & (SIZE-1);
        }
        Index(List<Rule> sorted) {
            rules=List.copyOf(sorted);
            if(rules.size()<128){buckets=null;return;}
            int[] frequency=new int[SIZE];
            for(var rule:rules) {
                String s=rule.required();
                for(int i=0;i+2<s.length();i++)frequency[window(s,i)]++;
            }
            buckets=new int[SIZE][];
            var lists=new HashMap<Integer,List<Integer>>();
            for(int rank=0;rank<rules.size();rank++) {
                String s=rules.get(rank).required();
                if(s.length()<3){unconditional.set(rank);continue;}
                int best=window(s,0);
                for(int i=1;i+2<s.length();i++){
                    int key=window(s,i);
                    if(frequency[key]<frequency[best])best=key;
                }
                lists.computeIfAbsent(best,k->new ArrayList<>()).add(rank);
            }
            lists.forEach((key,ranks)->buckets[key]=ranks.stream().mapToInt(Integer::intValue).toArray());
        }
        BitSet candidates(String text) {
            if(buckets==null)return null;
            var found=new BitSet(rules.size());
            found.or(unconditional);
            for(int i=0;i+2<text.length();i++) {
                int[] ranks=buckets[window(text,i)];
                if(ranks!=null)for(int rank:ranks)found.set(rank);
            }
            return found;
        }
    }
    public static List<Rule> load(Path path) throws IOException {
        if(!Files.exists(path))return List.of();var out=new ArrayList<Rule>();
        for(var element:TranslationManager.readObject(path).getAsJsonArray("rules")) {
            var row=element.getAsJsonObject();var scopes=new HashSet<String>();
            for(var scope:row.getAsJsonArray("scopes"))scopes.add(scope.getAsString());
            Map<String,String> styles=new LinkedHashMap<>();
            if(row.has("styleMappings"))for(var entry:row.getAsJsonObject("styleMappings").entrySet())styles.put(entry.getKey(),entry.getValue().getAsString());
            out.add(new Rule(Set.copyOf(scopes),new TranslationManager.Template(row.get("source").getAsString(),row.get("translation").getAsString()),Map.copyOf(styles)));
        }
        out.sort(Comparator.comparingInt((Rule r)->r.template().specificity).reversed());return List.copyOf(out);
    }
    public static TranslationManager.Match match(String text,String scope,TranslationManager manager) {
        if(text.length()>2048)return null;
        return manager.systemMatch(scope,text,()->uncachedMatch(text,scope,manager));
    }
    private static TranslationManager.Match uncachedMatch(String text,String scope,TranslationManager manager) {
        var index=manager.systemIndex(scope);
        if(index==null)return null;
        var candidates=index.candidates(text);
        for(int iRule=0;iRule<index.rules.size();iRule++) {
            if(candidates!=null) {
                iRule=candidates.nextSetBit(iRule);
                if(iRule<0)break;
            }
            var rule=index.rules.get(iRule);
            var template=rule.template();
            if(!rule.accepts(text))continue;
            var matcher=template.pattern.matcher(text);if(!matcher.matches())continue;
            var match=template.expand(text,matcher);
            var pieces=new ArrayList<TranslationManager.Piece>();
            var styles=new LinkedHashMap<>(rule.styles());
            for(var piece:match.pieces()) {
                String translated=null;
                if(piece.original())for(int i=0;i<rule.template().variables.size();i++)if(piece.start()==matcher.start(i+1)) {
                    String variable=rule.template().variables.get(i);
                    if(variable.equals("name"))translated=manager.translatedName(piece.text());
                    if(variable.equals("name") && translated==null && scope.equals("tablist"))translated=manager.scope("tablist").get(piece.text());
                    if(variable.equals("location"))translated=lookup(manager.scope("locations"),piece.text());
                    if(variable.equals("event"))translated=lookup(manager.scope("mining-events"),piece.text());
                }
                if(translated!=null) {
                    String from=piece.text(),to=translated;int leading=0;
                    while(leading<from.length() && leading<to.length() && from.charAt(leading)==to.charAt(leading) && !Character.isLetterOrDigit(from.charAt(leading)))leading++;
                    if(leading<from.length() && leading<to.length())styles.put(from.substring(leading),to.substring(leading));
                }
                pieces.add(translated==null?piece:new TranslationManager.Piece(translated,piece.start(),piece.end(),false));
            }
            return new TranslationManager.Match(match.rule(),List.copyOf(pieces),Map.copyOf(styles));
        }
        return null;
    }
    private static String lookup(Map<String,String> map,String key) {
        String exact=map.get(key);if(exact!=null)return exact;
        return map.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }
    public static Component translate(Component source,String scope,TranslationManager manager) {
        String plain=TranslationManager.plain(source.getString());
        // Trim padding without losing its style or offsets.
        int start=0,end=plain.length();while(start<end && Character.isWhitespace(plain.charAt(start)))start++;
        while(end>start && Character.isWhitespace(plain.charAt(end-1)))end--;
        var match=match(plain.substring(start,end),scope,manager);
        if(match!=null) {
            var pieces=new ArrayList<TranslationManager.Piece>();
            if(start>0)pieces.add(new TranslationManager.Piece(plain.substring(0,start),0,start,true));
            for(var p:match.pieces())pieces.add(new TranslationManager.Piece(p.text(),p.start()+start,p.end()+start,p.original()));
            if(end<plain.length())pieces.add(new TranslationManager.Piece(plain.substring(end),end,plain.length(),true));
            return TextTranslationEngine.apply(source,new TranslationManager.Match(match.rule(),pieces,match.styleMappings()));
        }
        if(source.getSiblings().isEmpty() && start==0 && end==plain.length() && plain.indexOf('\n')<0)return source;
        return TextTranslationEngine.translate(source,text->match(text,scope,manager));
    }
}

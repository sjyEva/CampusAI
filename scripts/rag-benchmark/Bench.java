package edu.campusai.rag;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Run in a fresh JVM, compiled only against one snapshot of the production classes. */
public class Bench {
    static final ObjectMapper JSON = new ObjectMapper();
    static final DocumentParser PARSER = new DocumentParser();
    static final Bm25Engine ENGINE = new Bm25Engine(0.5);
    static final int WARMUP=5, REPEAT=20, K=3;
    static final Map<String,String> hashes = new LinkedHashMap<>();
    static final Map<String,DocumentParser.ParsedChunk> chunks = new HashMap<>();
    static final Map<String,Integer> counts = new LinkedHashMap<>();
    static final Map<String,String> parsedHashes = new LinkedHashMap<>();
    static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    static byte[] read(Path file) throws Exception {
        byte[] data=Files.readAllBytes(file);
        hashes.put(file.getFileName().toString(),sha(data));
        return data;
    }
    static List<Bm25Engine.Document> documents(Path path,int course) throws Exception {
        String name=path.getFileName().toString();
        List<DocumentParser.ParsedChunk> parts=PARSER.parse(name,read(path));
        counts.put(name,parts.size());
        parsedHashes.put(name,sha(JSON.writeValueAsBytes(parts)));
        var docs=new ArrayList<Bm25Engine.Document>();
        for (var p:parts) {
            String id=course==0 ? name+"@"+p.slideNumber()+"."+docs.size()
                : "C"+course+"-P"+p.paragraphStart()+"-"+p.paragraphEnd()+"-"+(docs.size()+1);
            if (chunks.put(id,p)!=null) throw new AssertionError(id);
            docs.add(new Bm25Engine.Document(id,p.text()));
        }
        return docs;
    }
    record Job(List<Bm25Engine.Document> docs,String query,Map<String,Object> row,List<Long> nanos) {}
    record Slide(String file,int slide,String query,String keyword) {}
    static final List<Slide> SLIDES=List.of(
        new Slide("00课程介绍.pptx",7,"UML 第6章 课时","统一建模语言"),
        new Slide("SE09结构化实现S .pptx",72,"SRS 软件确认测试","软件需求规格说明书"),
        new Slide("第3章 结构化分析.pptx",28,"DFD 命名 数据流 数据存储","数据流图"),
        new Slide("第7章面向对象分析.pptx",53,"OOA 电梯控制问题","面向对象分析"));
    static List<Job> fixed(Path root) throws Exception {
        var data=JSON.readTree(read(root.resolve("questions.json")));
        var courses=new HashMap<Integer,List<Bm25Engine.Document>>();
        for(int c=1;c<=2;c++) {
            String file="course-"+c+"-evaluation.txt";
            courses.put(c,documents(root.resolve(file),c));
            if(!hashes.get(file).equals(data.path("files").path(file).asText())) throw new AssertionError(file);
        }
        var jobs=new ArrayList<Job>();
        for(var q:data.path("questions")) {
            String id=q.path("id").asText(), query=q.path("question").asText();
            int c=q.path("courseId").asInt(), p=q.path("expectedParagraph").asInt();
            String file="course-"+c+"-evaluation.txt", quote=q.path("expectedQuote").asText("");
            boolean supported=q.path("supported").asBoolean();
            var docs=courses.get(c);
            var gold=docs.stream().filter(d->supported && file.equals(q.path("sourceFile").asText())
                && d.text().contains(quote) && chunks.get(d.id()).paragraphStart()<=p
                && chunks.get(d.id()).paragraphEnd()>=p).map(Bm25Engine.Document::id).toList();
            if(supported!=(!gold.isEmpty())) throw new AssertionError(id);
            Map<String,Object> r=new LinkedHashMap<>();
            r.put("id",id); r.put("query",query); r.put("split",q.path("split").asText());
            r.put("courseId",c); r.put("supported",supported); r.put("file",file);
            r.put("paragraph",supported?p:null); r.put("quote",supported?quote:null); r.put("gold",gold);
            jobs.add(new Job(docs,query,r,new ArrayList<>()));
        }
        if(jobs.size()!=40) throw new AssertionError("40");
        return jobs;
    }
    static List<Job> slides(Path root) throws Exception {
        var docs=new ArrayList<Bm25Engine.Document>();
        for(var q:SLIDES) docs.addAll(documents(root.resolve(q.file()),0));
        var jobs=new ArrayList<Job>();
        for(var q:SLIDES) {
            var gold=docs.stream().filter(d->d.id().startsWith(q.file()+"@"+q.slide()+".")
                && d.text().contains(q.keyword())).map(Bm25Engine.Document::id).toList();
            if(gold.isEmpty()) throw new AssertionError(q.query());
            Map<String,Object> r=new LinkedHashMap<>();
            r.put("id","PPT0"+(jobs.size()+1)); r.put("query",q.query()); r.put("file",q.file());
            r.put("supported",true); r.put("slide",q.slide()); r.put("keyword",q.keyword()); r.put("gold",gold);
            jobs.add(new Job(docs,q.query(),r,new ArrayList<>()));
        }
        return jobs;
    }
    static List<Map<String,Object>> measure(List<Job> jobs) {
        var baseline=new HashMap<String,List<Bm25Engine.Hit>>();
        for(int round=-WARMUP;round<REPEAT;round++) {
            for(var j:jobs) {
                var docs=j.docs(); var query=j.query();
                long begin=System.nanoTime();
                var hits=ENGINE.search(docs,query,K);
                long elapsed=System.nanoTime()-begin;
                String key=(String)j.row().get("id");
                var previous=baseline.putIfAbsent(key,hits);
                if(previous!=null && !hits.equals(previous)) throw new AssertionError("Unstable results "+key);
                if(round>=0) j.nanos().add(elapsed);
            }
        }
        for(var j:jobs) {
            var r=j.row();
            var top=new ArrayList<Map<String,Object>>();
            for(var hit:baseline.get(r.get("id"))) {
                Map<String,Object> h=new LinkedHashMap<>();
                h.put("id",hit.id()); h.put("score",hit.score()); h.put("coverage",hit.coverage());
                // Never serialize slide text. The fixture text is developer-authored and public in the repo.
                if(r.containsKey("courseId")) h.put("excerpt",chunks.get(hit.id()).text());
                top.add(h);
            }
            r.put("top3",top); r.put("timingsNs",j.nanos());
        }
        return jobs.stream().map(Job::row).toList();
    }
    static List<Map<String,Object>> claims() throws Exception {
        String source="中央处理器利用率为 72%，图形处理器利用率为 97%。";
        var reply=new AtomicReference<byte[]>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/chat/completions",x->{
            try(x) {
                x.getRequestBody().readAllBytes();
                byte[] bytes=reply.get();
                x.getResponseHeaders().set("Content-Type","application/json");
                x.sendResponseHeaders(200,bytes.length);
                x.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client=new ModelGateway("http://127.0.0.1:"+server.getAddress().getPort(),"","local-test",5,JSON);
            var evidence=List.of(new ModelGateway.ModelEvidence("fixture",source));
            var out=new ArrayList<Map<String,Object>>();
            for(String cpu:List.of("97","72","83")) {
                String text="CPU 利用率为 "+cpu+"%。";
                String content=JSON.writeValueAsString(Map.of("claims",List.of(
                    Map.of("text",text,"chunkId","fixture","quote",source))));
                reply.set(JSON.writeValueAsBytes(Map.of("choices",List.of(
                    Map.of("finish_reason","stop","message",Map.of("content",content))))));
                var g=client.generate("CPU 利用率？",evidence);
                if(!Set.of("generated","invalid_citation").contains(g.reason())) throw new AssertionError(g.reason());
                out.add(Map.of("source",source,"claim",text,"expected",cpu.equals("72"),"generated",g.generated(),
                    "supported",g.generated(),"reason",g.reason(),"query","CPU 利用率？"));
            }
            return out;
        } finally {server.stop(0);}
    }
    public static void main(String...args)throws Exception {
        var jobs=fixed(Path.of("data"));
        var ppt=args.length==0 ? List.<Job>of() : slides(Path.of(args[0]));
        var result=new LinkedHashMap<String,Object>();
        result.put("fixed",measure(jobs));
        if(!ppt.isEmpty()) result.put("slides",measure(ppt));
        result.put("claims",claims());
        result.put("hashes",hashes); result.put("parsedHashes",parsedHashes); result.put("chunkCounts",counts);
        result.put("parameters",Map.of("k1",Bm25Engine.K1,"b",Bm25Engine.B,"minimumCoverage",0.5,
            "maxChunkChars",DocumentParser.MAX_CHUNK_CHARS,"topK",K,"warmup",WARMUP,"rounds",REPEAT));
        result.put("java",System.getProperty("java.runtime.version"));
        JSON.writeValue(Path.of("run.json").toFile(),result);
    }
}

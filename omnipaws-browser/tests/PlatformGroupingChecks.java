package app.omnipaws.browser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static app.omnipaws.browser.PlatformGroup.*;

public final class PlatformGroupingChecks {
    private static int checks;
    interface Op { void run() throws Exception; }
    static void ok(boolean yes, String detail) {
        checks++;
        if (!yes) throw new AssertionError(detail);
    }
    static void rejects(Op action, Class<? extends Exception> kind, String detail) throws Exception {
        try { action.run(); }
        catch (Exception expected) { ok(kind.isInstance(expected), detail);return; }
        throw new AssertionError(detail);
    }
    static PlatformGroup.Display row(Spaces s, int slot) throws IOException {
        for (PlatformGroup.Display d : PlatformGroup.displays(s)) if (d.entry.slot == slot) return d;
        throw new IOException("missing slot");
    }
    static String group(Spaces s, int slot) throws IOException {
        PlatformGroup g = row(s,slot).group;
        return g == null ? null : g.id;
    }
    static Path cat(Path root, Spaces.Entry e) { return root.resolve("space-category-" + e.id); }
    static Process peer(Path root, String... actions) throws Exception {
        List<String> args=new ArrayList<>(Arrays.asList(System.getProperty("java.home")+File.separator+
            "bin"+File.separator+"java","-cp",System.getProperty("java.class.path"),
            PlatformGroupingChecks.class.getName(),root.toString()));
        args.addAll(Arrays.asList(actions));
        return new ProcessBuilder(args).redirectErrorStream(true).start();
    }
    static int exit(Process p) throws Exception {
        if (!p.waitFor(20,TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("peer timed out"); }
        return p.exitValue();
    }
    static void worker(Path root, String[] args) throws Exception {
        Spaces store=new Spaces(root.toFile());
        switch(args[1]) {
            case "category":
                try { store.categorize(row(store,Integer.parseInt(args[2])).entry,args[3],args[4]); }
                catch (IOException stale) { System.exit(7); }
                break;
            case "rename":
                try { store.rename(new Spaces.Entry(Integer.parseInt(args[2]),args[3],args[4]),args[5]); }
                catch (IOException stale) { System.exit(7); }
                break;
            case "reopen":
                if (!args[3].equals(group(store,Integer.parseInt(args[2]))) ||
                        !args[4].equals(row(store,Integer.parseInt(args[2])).entry.name)) System.exit(8);
                break;
            default: throw new IllegalArgumentException();
        }
    }
    public static void main(String[] args) throws Exception {
        Path folder=Paths.get(args[0]);
        if(args.length>1) { worker(folder,args); return; }
        Path root=Files.createDirectory(folder);
        Spaces store=new Spaces(root.toFile());
        Set<String> ids=new LinkedHashSet<>(), links=new HashSet<>();
        for(PlatformGroup g:values()) {
            ok(ids.add(g.id)&&parse(g.id)==g&&Spaces.validCategory(g.id),"fixed catalog id");
            if(g==GENERAL) ok(g.home==null,"general has no homepage");
            else ok(links.add(g.home)&&WebPolicy.address(g.home).equals(g.home),"distinct canonical HTTPS homepage");
        }
        ok(ids.size()==6&&links.size()==5&&parse("https://wrong.invalid")==null&&!Spaces.validCategory("x"),"bounded catalog");
        Spaces.Entry old=store.create("既有空间"), work=store.create("测试工作",CHATGPT.id);
        ok(group(store,1).equals("general")&&Files.notExists(cat(root,old)),"existing v1 has no write/migration");
        ok(group(store,2).equals("chatgpt")&&Files.exists(cat(root,work)),"explicitly created grouped slot");
        byte[] registry=Files.readAllBytes(root.resolve("spaces.v1"));
        PlatformGroup.Display before=row(store,1);
        store.categorize(before.entry,"general",GLM.id);
        ok(Arrays.equals(registry,Files.readAllBytes(root.resolve("spaces.v1"))),"category never changes registry bytes");
        ok(group(store,1).equals("glm")&&store.list().get(0).same(old)&&store.list().get(0).suffix().equals(old.suffix()),"existing ID/suffix preserved");
        ok(GLM.matchesCategory(GLM,"智谱")&&GLM.matchesCategory(GLM,"gLm"),"platform search");
        ok(matches(GLM,old,"既有")&&matches(GLM,old,"账号1")&&!matches(GLM,old,"Grok"),"alias/number search independent");
        ok(matches(CHATGPT,work,"CHATGPT")&&matches(CHATGPT,work,"工作"),"case-insensitive and Chinese search");
        ok(!matches(CHATGPT,work,"a@example.invalid"),"does not search private notes");
        rejects(()->store.categorize(before.entry,"general",GROK.id),IOException.class,"stale category edits cannot overwrite");
        rejects(()->store.categorize(new Spaces.Entry(1,work.id,"错号"),"glm",GROK.id),IOException.class,"wrong ID/slot");
        rejects(()->store.categorize(old,"glm","https://other.invalid"),IllegalArgumentException.class,"invalid category");
        rejects(()->store.create("无效","bad"),IllegalArgumentException.class,"invalid group never creates space");
        ok(group(store,1).equals("glm")&&store.list().size()==2,"negative actions unchanged");
        Spaces.Lease active=store.activate(old);
        byte[] note=Files.readAllBytes(cat(root,old));
        Spaces.Entry renamed=store.rename(old,"新别名");
        ok(renamed.same(old)&&renamed.suffix().equals(old.suffix())&&store.current(active),"manual rename preserves identity and active lease");
        ok(store.list().get(0).name.equals("新别名")&&Arrays.equals(note,Files.readAllBytes(cat(root,old))),"alias persisted without category rewrite");
        rejects(()->store.rename(old,"过期名字"),IOException.class,"stale alias edit");
        rejects(()->store.rename(renamed,"测试工作"),IllegalArgumentException.class,"duplicate alias");
        ok(store.category(active).equals("glm"),"active lease reads selected category");
        store.categorize(renamed,"glm",DEEPSEEK.id);
        ok(store.category(active).equals("deepseek"),"click must re-check previously displayed homepage choice");
        store.activate(work);
        rejects(()->store.category(active),IOException.class,"old lease cannot navigate via category");
        ok(group(store,1).equals("deepseek")&&group(store,2).equals("chatgpt"),"spaces remain independent");
        Files.write(cat(root,old),"https://malformed.invalid".getBytes(StandardCharsets.US_ASCII));
        ok(row(store,1).group==null&&group(store,2).equals("chatgpt"),"corrupt metadata only marks this category unconfirmed");
        Spaces.Lease reopened=store.activate(renamed);
        rejects(()->store.category(reopened),IOException.class,"invalid category has no active shortcut");
        store.categorize(row(store,1).entry,null,CLAUDE.id);
        ok(store.category(reopened).equals("claude"),"explicit repair can reclassify valid regular metadata");
        Files.delete(cat(root,old));
        Path target=Files.write(root.resolve("untouched-target"),"untouched".getBytes(StandardCharsets.US_ASCII));
        Files.createSymbolicLink(cat(root,old),target);
        ok(row(store,1).group==null,"symbolic link rejected");
        rejects(()->store.categorize(row(store,1).entry,null,GROK.id),IOException.class,"do not overwrite/reinterpret link");
        ok(Files.readString(target).equals("untouched"),"category link target stayed untouched");
        Files.delete(cat(root,old)); // synthetic fixture only
        store.categorize(row(store,1).entry,"general",DEEPSEEK.id);

        Process a=peer(root,"category","1","deepseek","glm");
        Process b=peer(root,"category","1","deepseek","grok");
        int aa=exit(a),bb=exit(b);
        ok((aa==0&&bb==7)||(bb==0&&aa==7),"cross-process single category winner");
        String winner=group(store,1);
        ok(winner.equals("glm")||winner.equals("grok"),"category persisted winner");
        a=peer(root,"rename","1",old.id,"新别名","并发甲");
        b=peer(root,"rename","1",old.id,"新别名","并发乙");
        aa=exit(a);bb=exit(b);
        ok((aa==0&&bb==7)||(bb==0&&aa==7),"cross-process single rename winner");
        Spaces.Entry finalEntry=row(store,1).entry;
        ok(finalEntry.same(old)&&group(store,1).equals(winner),"concurrent edits keep same ID/category");
        a=peer(root,"reopen","1",winner,finalEntry.name);
        ok(exit(a)==0,"independent restart reads same alias/category");

        Spaces flaky=new Spaces(root.toFile(),(from,to)->{
            if(to.getFileName().toString().startsWith("space-category-")) throw new IOException("fixture failure");
            Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        });
        rejects(()->flaky.categorize(finalEntry,winner,CLAUDE.id),IOException.class,"failed category publication");
        ok(group(store,1).equals(winner),"failed edit retained old group");
        rejects(()->flaky.create("创建后保存分类失败",GROK.id),IOException.class,"failure after durable registration");
        ok(store.list().size()==3&&group(store,3).equals("general"),"created ID remains accessible as general");
        for(int i=4;i<=Spaces.LIMIT;i++) store.create("本机"+i);
        rejects(()->store.create("第九个",DEEPSEEK.id),IllegalStateException.class,"all categories share eight-space cap");
        ok(store.list().size()==8&&row(store,1).entry.same(old),"cap never recycles/renumbers spaces");
        System.out.println("PLATFORM_GROUP_JVM_PASS checks="+checks+" peers=5 total_cap=8 device=NOT_TESTED");
    }
}

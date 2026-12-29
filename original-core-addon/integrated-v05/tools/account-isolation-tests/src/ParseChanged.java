import java.nio.file.*;
import java.util.*;
import javax.tools.*;
import com.sun.source.util.JavacTask;
public class ParseChanged {
 public static void main(String[] args)throws Exception{
  List<String> names=Files.readAllLines(Path.of(args[0])).stream().map(n->args[1]+"/"+n).toList();
  JavaCompiler c=ToolProvider.getSystemJavaCompiler();
  DiagnosticCollector<JavaFileObject> problems=new DiagnosticCollector<>();
  try(StandardJavaFileManager mgr=c.getStandardFileManager(problems,Locale.ROOT,java.nio.charset.StandardCharsets.UTF_8)){
   JavacTask task=(JavacTask)c.getTask(null,mgr,problems,List.of("-proc:none"),null,mgr.getJavaFileObjectsFromStrings(names));
   task.parse();
   for(var d:problems.getDiagnostics())if(d.getKind()==Diagnostic.Kind.ERROR)throw new AssertionError(d);
   System.out.println("JAVA_PARSE_ONLY PASS files="+names.size());
  }
 }
}

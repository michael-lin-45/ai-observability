import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;import java.sql.*;import java.util.*;
public final class QueryAdmissionColdRows {
 public static void main(String[] args)throws Exception {
  Class.forName("org.h2.Driver");var tables=new LinkedHashMap<String,Object>();
  try(var c=DriverManager.getConnection(args[0],"sa","")){
   c.setReadOnly(true);
   for(String table:List.of("metric_fact","session_fact_events","session_turns","spans","logs")){
    var rows=new ArrayList<Map<String,Object>>();try(var s=c.createStatement();var r=s.executeQuery("SELECT * FROM "+table)){
     var meta=r.getMetaData();while(r.next()){
      var row=new LinkedHashMap<String,Object>();for(int i=1;i<=meta.getColumnCount();i++){
       Object v=r.getObject(i);if(v instanceof Clob clob)v=clob.getSubString(1,Math.toIntExact(clob.length()));else if(v!=null && !(v instanceof Number) && !(v instanceof Boolean))v=v.toString();
       row.put(meta.getColumnLabel(i).toLowerCase(Locale.ROOT),v);
      }rows.add(row);
     }
    }tables.put(table,rows);
   }
  }
  Files.writeString(Path.of(args[1]),new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(tables),StandardOpenOption.CREATE_NEW);
 }
}

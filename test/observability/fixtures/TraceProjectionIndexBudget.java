import com.observability.repository.SpanRepository;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.data.jpa.repository.Query;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.*;

/** Exercises the actual delivered schema and repository SQL; fixture is not native business evidence. */
class TraceProjectionIndexBudget {
 public static void main(String[] args)throws Exception {
  try(var db=DriverManager.getConnection("jdbc:h2:mem:index-budget;MODE=MySQL;DATABASE_TO_LOWER=TRUE","sa","")) {
   ScriptUtils.executeSqlScript(db,new FileSystemResource(args[0]));
   db.setAutoCommit(false);
   try(var insert=db.prepareStatement("INSERT INTO spans(trace_id,span_id,system_key,start_time,operation_name,attributes,business_candidate_v1) VALUES(?,?,?,?,?,?,?)")) {
    for(int n=0;n<10050;n++) {
     insert.setString(1,"trace-"+n);insert.setString(2,"span-"+n);insert.setString(3,n%2==0?"a":"z");
     insert.setTimestamp(4,Timestamp.from(Instant.parse("2026-10-01T00:00:00Z").plusSeconds(n)));
     insert.setString(5,n<50?"L0:fixture":"scheduler");insert.setString(6,"{}");insert.setBoolean(7,n<50);insert.addBatch();
    }
    insert.executeBatch();db.commit();
   }
   var jdbc=new NamedParameterJdbcTemplate(new SingleConnectionDataSource(db,true));
   var params=Map.of("from",Timestamp.from(Instant.EPOCH),"systemKeys",List.of("a","z"),"limit",10,"offset",0);
   String sql=SpanRepository.class.getMethod("findBusinessTracePageSince",Instant.class,int.class,int.class,Collection.class).getAnnotation(Query.class).value();
   var rows=jdbc.queryForList(sql,params);
   if(rows.size()!=10||((Number)rows.get(0).get("total_cnt")).longValue()!=50)throw new AssertionError("Candidate/count semantics changed");
   String plan=jdbc.queryForObject("EXPLAIN ANALYZE "+sql,params,String.class);
   var scan=Pattern.compile("scanCount: ([0-9]+)").matcher(plan);long sum=0;while(scan.find())sum+=Long.parseLong(scan.group(1));
   System.out.println("INDEX_ENTRIES_SCANNED="+sum+" NOISE_ROWS=10000 BUSINESS_ROWS=50");
   if(sum>300){System.out.println(plan);throw new AssertionError("Projected multi-system query scans false candidates: "+sum+" > 300");}
  }
 }
}

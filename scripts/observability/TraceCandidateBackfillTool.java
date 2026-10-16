import com.observability.repository.SpanBusinessCandidate;
import com.observability.repository.SpanCandidateBackfill;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Offline-copy operator tool. Wrapper verifies backup/path; no credentials, bodies or IDs in output. */
class TraceCandidateBackfillTool {
    public static void main(String[] args) throws Exception {
        if(args.length!=4) throw new IllegalArgumentException("Expected database base path, apply boolean, batch size, backup base path");
        String base=Path.of(args[0]).toAbsolutePath().normalize().toString().replace('\\','/');
        boolean apply=Boolean.parseBoolean(args[1]); int size=Integer.parseInt(args[2]);
        Map<String,Object> report=new LinkedHashMap<>();
        String verifiedSourceHash;
        try(Connection readonly=open(base,true)) {
            verifiedSourceHash=sourceHash(readonly);
            report.put("mode",apply?"APPLY_OFFLINE_COPY":"READ_ONLY_PREFLIGHT");
            report.put("spanRows",scalar(readonly,"SELECT COUNT(*) FROM spans"));
            boolean column;
            try(var cols=readonly.getMetaData().getColumns(null,null,"spans","business_candidate_v1")){column=cols.next();}
            report.put("projectionColumnPresent",column);
            // A restored DB may persist DB_CLOSE_DELAY=-1. Closing JDBC alone then leaves this
            // process's engine in ACCESS_MODE_DATA=r; explicitly close only our offline engine.
            try(var shutdown=readonly.createStatement()){shutdown.execute("SHUTDOWN");}
            if(!apply){System.out.println(new ObjectMapper().writeValueAsString(report));return;}
        }
        String backup=Path.of(args[3]).toAbsolutePath().normalize().toString().replace('\\','/');
        if(base.equalsIgnoreCase(backup)) throw new IllegalArgumentException("DISTINCT_BACKUP_REQUIRED");
        try(Connection readonlyBackup=open(backup,true)) {
            String backupHash=sourceHash(readonlyBackup);
            try(var shutdown=readonlyBackup.createStatement()){shutdown.execute("SHUTDOWN");}
            if(!verifiedSourceHash.equals(backupHash))
                throw new IllegalStateException("BACKUP_SOURCE_SCHEMA_OR_CONTENT_DIFFERS_NO_WRITE");
        }
        try(Connection db=open(base,false)) {
            String before=sourceHash(db);
            if(!verifiedSourceHash.equals(before)) throw new IllegalStateException("SOURCE_CHANGED_AFTER_PREFLIGHT");
            try(var statement=db.createStatement()) {
                statement.execute("ALTER TABLE spans ADD COLUMN IF NOT EXISTS business_candidate_v1 BOOLEAN");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_spans_system_candidate_time_trace ON spans(system_key,business_candidate_v1,start_time,trace_id)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_spans_candidate_system_time_trace ON spans(business_candidate_v1,system_key,start_time,trace_id)");
            }
            List<String> systems=new ArrayList<>();
            try(var statement=db.createStatement();var rows=statement.executeQuery("SELECT system_key FROM obs_system WHERE system_key<>'UNKNOWN' ORDER BY system_key")) {
                while(rows.next()) systems.add(rows.getString(1));
            }
            if(systems.isEmpty()) throw new IllegalStateException("NO_REGISTERED_SYSTEMS");
            var named=new NamedParameterJdbcTemplate(new SingleConnectionDataSource(db,true));
            String legacy="SELECT trace_id,MIN(start_time) AS first_time,MAX(start_time) AS last_time FROM ("+SpanBusinessCandidate.SCOPED_LEGACY_ROWS+") c GROUP BY trace_id ORDER BY trace_id";
            String projected="SELECT trace_id,MIN(start_time) AS first_time,MAX(start_time) AS last_time FROM ("+SpanBusinessCandidate.PROJECTED_ROWS+") c GROUP BY trace_id ORDER BY trace_id";
            Map<String,Object> parameters=Map.of("from",Timestamp.from(Instant.EPOCH),"systemKeys",systems);
            var baseline=named.queryForList(legacy,parameters);
            long cutoff=scalar(db,"SELECT COALESCE(MAX(id),0) FROM spans");
            long after=0,updated=0,batches=0;
            db.setAutoCommit(false);
            try {
                while(after<cutoff) {
                    var batch=SpanCandidateBackfill.runBatch(db,after,cutoff,size);
                    db.commit(); after=batch.nextId(); updated+=batch.updated(); batches++;
                    if(batch.scanned()==0) break;
                }
            } catch(Exception error){db.rollback();throw error;}
            db.setAutoCommit(true);
            var optimized=named.queryForList(projected,parameters);
            if(!baseline.equals(optimized)) throw new IllegalStateException("TRACE_CANDIDATE_EQUIVALENCE_FAILED");
            String afterHash=sourceHash(db);
            if(!before.equals(afterHash)) throw new IllegalStateException("SOURCE_COLUMNS_CHANGED");
            report.put("sourceHashBefore",before);report.put("sourceHashAfter",afterHash);
            report.put("traceGroups",baseline.size());report.put("allTraceIdsAndMinMaxEquivalent",true);
            report.put("updated",updated);report.put("batches",batches);report.put("cutoffId",cutoff);
            report.put("remainingNull",scalar(db,"SELECT COUNT(*) FROM spans WHERE business_candidate_v1 IS NULL"));
            List<Map<String,Object>> samples=new ArrayList<>();
            String query="SELECT trace_id,COUNT(*) OVER() AS total_cnt FROM ("+SpanBusinessCandidate.PROJECTED_ROWS+") c GROUP BY trace_id ORDER BY MIN(start_time) DESC LIMIT 10";
            for(int n=0;n<3;n++) {
                long start=System.nanoTime();var result=named.queryForList(query,parameters);
                samples.add(Map.of("ordinal",n,"durationMs",(System.nanoTime()-start)/1_000_000.0,"rows",result.size(),"total",result.isEmpty()?0:result.get(0).get("total_cnt")));
            }
            report.put("projectedSqlSamples",samples);
            report.put("boundary","Offline-copy SQL only, not browser first-screen or OS disk-cold acceptance");
            System.out.println(new ObjectMapper().writeValueAsString(report));
        }
    }
    static Connection open(String base,boolean readOnly) throws SQLException {
        return DriverManager.getConnection("jdbc:h2:file:"+base+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE"
                +(readOnly?";ACCESS_MODE_DATA=r":""),"sa","");
    }
    static long scalar(Connection db,String sql) throws Exception {
        try(var s=db.createStatement();var r=s.executeQuery(sql)){r.next();return r.getLong(1);}
    }
    static String sourceHash(Connection db) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(var s=db.createStatement();var rows=s.executeQuery("SELECT * FROM spans ORDER BY id")) {
            var meta=rows.getMetaData();
            for(int n=1;n<=meta.getColumnCount();n++) {
                if(meta.getColumnName(n).equalsIgnoreCase("business_candidate_v1")) continue;
                digest.update((meta.getColumnName(n)+":"+meta.getColumnType(n)+":"+meta.getPrecision(n)+":"+meta.getScale(n)+":"+meta.isNullable(n)+";").getBytes(StandardCharsets.UTF_8));
            }
            long count=0;
            while(rows.next()) {
              digest.update((byte)2);count++;
              for(int n=1;n<=meta.getColumnCount();n++) {
                if(meta.getColumnName(n).equalsIgnoreCase("business_candidate_v1")) continue;
                String value=rows.getString(n);
                if(value==null){digest.update((byte)0);continue;}
                byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
                digest.update((byte)1);digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);
              }
            }
            digest.update(java.nio.ByteBuffer.allocate(8).putLong(count).array());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}

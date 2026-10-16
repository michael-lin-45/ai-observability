import java.sql.*;

/** Small operator contract fixture only. Never a business/native acceptance sample. */
class TraceProjectionOperatorFixture {
    public static void main(String[] args) throws Exception {
        try(var db=DriverManager.getConnection("jdbc:h2:file:"+args[0]+";MODE=MySQL;DATABASE_TO_LOWER=TRUE","sa","")) {
            try(var s=db.createStatement()) {
                switch(args[1]) {
                    case "create" -> {
                        s.execute("SET DB_CLOSE_DELAY -1");
                        s.execute("CREATE TABLE spans(id BIGINT PRIMARY KEY,system_key VARCHAR(64),trace_id VARCHAR(64),operation_name VARCHAR(256),start_time TIMESTAMP,attributes CLOB)");
                        s.execute("CREATE TABLE obs_system(system_key VARCHAR(64) PRIMARY KEY)");
                        s.execute("INSERT INTO obs_system VALUES('fixture-a'),('fixture-b')");
                        for(int n=1;n<=5;n++) s.execute("INSERT INTO spans VALUES("+n+",'fixture-a','trace-"+n+"','"+(n%2==0?"scheduler":"L0:fixture")+"',TIMESTAMP '2026-10-01 00:00:00','{}')");
                    }
                    case "partial" -> {
                        s.execute("ALTER TABLE spans ADD COLUMN business_candidate_v1 BOOLEAN");
                        s.execute("UPDATE spans SET business_candidate_v1=(id=1) WHERE id<=2");
                    }
                    case "append" -> s.execute("INSERT INTO spans(id,system_key,trace_id,operation_name,start_time,attributes) VALUES(6,'fixture-b','new-source','L0:fixture',TIMESTAMP '2026-10-02 00:00:00','{}')");
                    case "schema-drift" -> s.execute("ALTER TABLE spans ADD COLUMN new_source_field VARCHAR");
                    case "null-count" -> {
                        try(var r=s.executeQuery("SELECT COUNT(*) FROM spans WHERE business_candidate_v1 IS NULL")){r.next();System.out.println(r.getLong(1));}
                    }
                    default -> throw new IllegalArgumentException("Unsupported fixture action");
                }
            }
        }
    }
}

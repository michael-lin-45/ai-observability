import java.sql.*;
import java.util.*;

class G3Read {
    static void dump(Statement c,String label,String sql) throws SQLException {
        try (var r=c.executeQuery(sql)) {
            while(r.next()) {
                StringJoiner line=new StringJoiner("|").add(label);
                for (int i=1;i<=r.getMetaData().getColumnCount();i++) {
                    int type=r.getMetaData().getColumnType(i);
                    if (type==Types.TIMESTAMP || type==Types.TIMESTAMP_WITH_TIMEZONE) line.add(""+r.getTimestamp(i).getTime());
                    else line.add(r.getString(i));
                }
                System.out.println(line);
            }
        }
    }
    public static void main(String[] args) throws Exception {
        String url="jdbc:h2:file:"+args[0]+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;AUTO_SERVER=FALSE";
        try (var db=DriverManager.getConnection(url,"sa","");var c=db.createStatement()) {
            dump(c,"M","select (select count(*) from metrics_agg), (select count(*) from metric_fact),"+
                "(select count(*) from auth_user where enabled=true),(select count(*) from obs_user_system_scope),"+
                "(select count(*) from auth_user_role)");
            dump(c,"S","select system_key,trace_id,span_id,parent_span_id from spans order by id");
            dump(c,"R","select system_key,source_metric_name,reason,count_value from obs_metric_rejection");
            boolean online=args[1].equals("online");
            if(online) dump(c,"P","select receipt_id,producer,event_id,point_no,source_version,seq_no,outcome,reason,revision,digest "+
                "from m1_receipt order by receipt_id");
            dump(c,"F","select f.system_key,f.metric_id,f.window_end,f.metric_value,f.sample_count,f.sample_sum,"+
                "f.bucket_counts_json,f.explicit_bounds_json,f.tags_json,f.fingerprint,f.temporality,"+
                (online?"a.producer,a.event_id,a.request_id,a.point_no":"null,null,null,null")+
                " from metric_fact f "+(online?"left join m1_entry a on a.domain_key=f.system_key and "+
                "a.fact_key=f.fingerprint and a.effective=true ":"")+"order by f.id");
        }
    }
}

import java.sql.*;
public class SqliteArtifactReviewProbe {
 public static void main(String[] args)throws Exception{
  Class<?> nested=Class.forName("org.sqlite.core.SafeStmtPtr$SafePtrLongFunction");
  Class.forName("org.sqlite.JDBC");
  try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:");Statement s=c.createStatement()){
   s.execute("CREATE TABLE probe(sequence_no INTEGER)");s.execute("INSERT INTO probe VALUES(1)");
   try(ResultSet r=s.executeQuery("SELECT sequence_no FROM probe")){
    if(!r.next() || r.getLong(1)!=1)throw new AssertionError("SQLite read failed");
   }
  }
  System.out.println("CURRENT_SQLITE_CLASS_AND_GETLONG=PASS");
  System.out.println("SQLITE_SOURCE="+nested.getProtectionDomain().getCodeSource().getLocation().toString());
 }
}
package gg.valkyria.discord;
import java.sql.*;
import java.nio.file.Path;
import java.util.*;
final class LinkStore implements AutoCloseable {
    private final Connection db;
    LinkStore(Path path)throws SQLException{
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(Statement s=db.createStatement()){
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA busy_timeout=5000");
            s.execute("CREATE TABLE IF NOT EXISTS links (minecraft TEXT PRIMARY KEY, discord TEXT UNIQUE NOT NULL)");
        }
    }
    synchronized String discord(UUID id)throws SQLException{
        try(var s=db.prepareStatement("SELECT discord FROM links WHERE minecraft=?")){s.setString(1,id.toString());try(var r=s.executeQuery()){return r.next()?r.getString(1):null;}}
    }
    synchronized UUID minecraft(String id)throws SQLException{
        try(var s=db.prepareStatement("SELECT minecraft FROM links WHERE discord=?")){s.setString(1,id);try(var r=s.executeQuery()){return r.next()?UUID.fromString(r.getString(1)):null;}}
    }
    synchronized boolean link(UUID mc,String dc)throws SQLException{
        try(var s=db.prepareStatement("INSERT OR IGNORE INTO links VALUES (?,?)")){s.setString(1,mc.toString());s.setString(2,dc);return s.executeUpdate()==1;}
    }
    synchronized String unlink(UUID id)throws SQLException{
        String old=discord(id);try(var s=db.prepareStatement("DELETE FROM links WHERE minecraft=?")){s.setString(1,id.toString());s.executeUpdate();}return old;
    }
    public synchronized void close()throws SQLException{db.close();}
}

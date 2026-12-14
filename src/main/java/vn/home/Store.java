package vn.home;

import com.zaxxer.hikari.*;
import java.sql.*;
import java.util.*;
import java.text.Normalizer;

final class Store implements AutoCloseable {
    record Point(UUID world,double x,double y,double z,float yaw,float pitch) {}
    record Home(int slot,String name,String icon,Point point,UUID revision) {}
    static final class Conflict extends Exception {
        Conflict(String key){super(key);}
    }
    static int limit(int fallback,Collection<String> permissions){
        int highest=-1;
        for(String perm:permissions){
            if(perm.equals("vnesehome.limit.unlimited")) return 100;
            if(perm.matches("vnesehome\\.limit\\.[0-9]{1,9}")) highest=Math.max(highest,Integer.parseInt(perm.substring(perm.lastIndexOf('.')+1)));
        }
        return Math.clamp(highest<0?fallback:highest,0,100);
    }
    static String clean(String name){return Normalizer.normalize(name.strip(),Normalizer.Form.NFC);}
    static int number(String name){
        String value=clean(name).toLowerCase(Locale.ROOT);
        if(!value.matches("(?:home *)?[0-9]+")) return -1;
        String n=value.replaceFirst("^home *","");
        return n.length()>3?101:Integer.parseInt(n);
    }
    static Home find(Map<Integer,Home> homes,String name){
        int n=number(name);
        if(n>=0) return homes.get(n);
        return homes.values().stream().filter(h->h.name.equalsIgnoreCase(clean(name))).findFirst().orElse(null);
    }
    private static String validate(Map<Integer,Home> homes,int slot,String name) throws Conflict {
        String value=clean(name);
        if(!value.matches("[\\p{L}\\p{M}\\p{N} _-]{1,24}") || (number(value)>=0 && !value.equalsIgnoreCase("Home "+slot))) throw new Conflict("invalid");
        if(homes.values().stream().anyMatch(h->h.slot!=slot && h.name.equalsIgnoreCase(value))) throw new Conflict("duplicate");
        return value;
    }
    private final HikariDataSource pool;
    private final boolean mysql;
    Store(HikariConfig cfg,boolean mysql) throws SQLException {
        this.mysql=mysql;
        pool=new HikariDataSource(cfg);
        try(var c=pool.getConnection();var s=c.createStatement()){
            String suffix=mysql?" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4":"";
            s.execute("CREATE TABLE IF NOT EXISTS vh_owners (owner_id CHAR(36) PRIMARY KEY)"+suffix);
            s.execute("CREATE TABLE IF NOT EXISTS vh_homes (owner_id CHAR(36) NOT NULL, slot_id INT NOT NULL, title VARCHAR(64) NOT NULL, icon VARCHAR(80) NOT NULL, world_id CHAR(36) NOT NULL, px DOUBLE NOT NULL, py DOUBLE NOT NULL, pz DOUBLE NOT NULL, yaw DOUBLE NOT NULL, pitch DOUBLE NOT NULL, revision CHAR(36) NOT NULL, PRIMARY KEY(owner_id,slot_id))"+suffix);
        }catch(SQLException ex){close();throw ex;}
    }
    Map<Integer,Home> list(UUID owner) throws SQLException {
        try(var c=pool.getConnection()){return read(c,owner);}
    }
    private Map<Integer,Home> read(Connection c,UUID owner) throws SQLException {
        Map<Integer,Home> result=new TreeMap<>();
        try(var q=c.prepareStatement("SELECT * FROM vh_homes WHERE owner_id=?")){
            q.setString(1,owner.toString());
            try(var r=q.executeQuery()){
                while(r.next()){
                    var point=new Point(UUID.fromString(r.getString("world_id")),r.getDouble("px"),r.getDouble("py"),r.getDouble("pz"),r.getFloat("yaw"),r.getFloat("pitch"));
                    int slot=r.getInt("slot_id");
                    result.put(slot,new Home(slot,r.getString("title"),r.getString("icon"),point,UUID.fromString(r.getString("revision"))));
                }
            }
        }
        return result;
    }
    private interface Edit { Home apply(Map<Integer,Home> homes) throws Conflict; }
    private Home edit(UUID owner,Edit edit,boolean delete) throws SQLException,Conflict {
        try(var c=pool.getConnection()){
            c.setAutoCommit(false);
            try {
                // Acquire the owner's write lock before checking names and quota.
                try(var q=c.prepareStatement("INSERT INTO vh_owners(owner_id) VALUES (?) "+(mysql?"ON DUPLICATE KEY UPDATE owner_id=owner_id":"ON CONFLICT(owner_id) DO NOTHING"))){
                    q.setString(1,owner.toString());q.executeUpdate();
                }
                Home h=edit.apply(read(c,owner));
                try(var q=c.prepareStatement(delete?"DELETE FROM vh_homes WHERE owner_id=? AND slot_id=?":"REPLACE INTO vh_homes(owner_id,slot_id,title,icon,world_id,px,py,pz,yaw,pitch,revision) VALUES(?,?,?,?,?,?,?,?,?,?,?)")){
                    q.setString(1,owner.toString());q.setInt(2,h.slot);
                    if(!delete){
                        q.setString(3,h.name);q.setString(4,h.icon);q.setString(5,h.point.world.toString());
                        q.setDouble(6,h.point.x);q.setDouble(7,h.point.y);q.setDouble(8,h.point.z);
                        q.setFloat(9,h.point.yaw);q.setFloat(10,h.point.pitch);q.setString(11,h.revision.toString());
                    }
                    q.executeUpdate();
                }
                c.commit();return h;
            } catch(SQLException|Conflict|RuntimeException ex){c.rollback();throw ex;}
        }
    }
    Home create(UUID owner,int limit,int requested,String name,Point point) throws SQLException,Conflict {
        return edit(owner,homes->{
            int max=Math.min(100,limit);
            if(homes.size()>=max || requested>max || requested<0) throw new Conflict("limit");
            int slot=requested;
            if(slot==0){slot=1;while(homes.containsKey(slot))slot++;}
            if(homes.containsKey(slot)) throw new Conflict("changed");
            String title=validate(homes,slot,name.isEmpty()?"Home "+slot:name);
            return new Home(slot,title,"WHITE_BED",point,UUID.randomUUID());
        },false);
    }
    Home update(UUID owner,Home expected,String name,String icon,boolean delete) throws SQLException,Conflict {
        return edit(owner,homes->{
            var old=homes.get(expected.slot);
            if(old==null || !old.revision.equals(expected.revision)) throw new Conflict("changed");
            if(delete) return old;
            return new Home(old.slot,name==null?old.name:validate(homes,old.slot,name),icon==null?old.icon:icon,old.point,UUID.randomUUID());
        },delete);
    }
    public void close(){pool.close();}
}

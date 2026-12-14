package vn.home;

import com.zaxxer.hikari.HikariConfig;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.logging.Level;
import static vn.home.Store.*;

public final class Homes extends JavaPlugin {
    private final ExecutorService worker=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("vnesehome-db").factory());
    private final Set<UUID> busy=ConcurrentHashMap.newKeySet();
    private Store store;
    private Menus menus;
    private YamlConfiguration messages,sounds;
    private YamlConfiguration load(String file) throws Exception {
        File f=new File(getDataFolder(),file);
        if(!f.exists()) saveResource(file,false);
        var config=new YamlConfiguration(); config.load(f);
        try(var reader=new java.io.InputStreamReader(Objects.requireNonNull(getResource(file)),java.nio.charset.StandardCharsets.UTF_8)){
            config.setDefaults(YamlConfiguration.loadConfiguration(reader));
        }
        return config;
    }
    @Override public void onEnable(){
        try {
            saveDefaultConfig();messages=load("messages.yml");sounds=load("sounds.yml");
            var db=load("database.yml");var cfg=new HikariConfig();cfg.setConnectionTimeout(5000);
            boolean mysql=switch(db.getString("type","").toLowerCase(Locale.ROOT)){
                case "mysql" -> true; case "sqlite" -> false;
                default -> throw new IllegalArgumentException("Chỉ hỗ trợ sqlite hoặc mysql");
            };
            if(mysql){
                var ds=new com.mysql.cj.jdbc.MysqlDataSource();
                ds.setServerName(db.getString("mysql.host"));ds.setPort(db.getInt("mysql.port",3306));
                ds.setDatabaseName(db.getString("mysql.database"));cfg.setDataSource(ds);
                cfg.setUsername(db.getString("mysql.username"));cfg.setPassword(db.getString("mysql.password"));
                cfg.setMaximumPoolSize(db.getInt("mysql.pool-size",4));
            }else{
                var ds=new org.sqlite.SQLiteDataSource();
                ds.setUrl("jdbc:sqlite:"+new File(getDataFolder(),"homes.db").getAbsolutePath());
                cfg.setDataSource(ds);cfg.setMaximumPoolSize(1);
            }
            store=new Store(cfg,mysql);menus=new Menus(this);
            Bukkit.getPluginManager().registerEvents(menus,this);
        }catch(Exception e){getLogger().log(Level.SEVERE,"Không thể mở dữ liệu nhà",e);Bukkit.getPluginManager().disablePlugin(this);}
    }
    @Override public void onDisable(){
        worker.shutdown();
        try {if(!worker.awaitTermination(5,TimeUnit.SECONDS))worker.shutdownNow();}
        catch(InterruptedException ex){Thread.currentThread().interrupt();worker.shutdownNow();}
        if(store!=null)store.close();
    }
    void sound(Player p,String key){
        String sound=key.equals("success")?"entity.enderman.teleport":sounds.getString(key,"");
        if(!sound.isBlank())p.playSound(p.getLocation(),sound,0.6f,1f);
    }
    void tell(CommandSender sender,String key,String name){
        var msg=LegacyComponentSerializer.legacyAmpersand().deserialize(messages.getString(key,"&cLỗi cấu hình.").replace("<name>",name));
        sender.sendMessage(msg);
        if(sender instanceof Player p){p.sendActionBar(msg);sound(p,key);}
    }
    int max(Player p){return Store.limit(getConfig().getInt("default-limit",3),p.getEffectivePermissions().stream()
        .filter(info->info.getValue()).map(info->info.getPermission()).toList());}
    void later(Player p,Runnable action){if(isEnabled())p.getScheduler().run(this,t->action.run(),null);}
    private <T> void query(Player p,Callable<T> work,Consumer<T> callback){
        UUID id=p.getUniqueId();
        if(!busy.add(id)){tell(p,"busy","");return;}
        worker.execute(()->{
            Runnable answer;
            try { T result=work.call();answer=()->callback.accept(result); }
            catch(Conflict ex){answer=()->tell(p,ex.getMessage(),"");}
            catch(Exception ex){getLogger().log(Level.SEVERE,"Lỗi nhà của "+id,ex);answer=()->tell(p,"error","");}
            Runnable next=answer;
            if(!isEnabled() || p.getScheduler().run(this,t->{busy.remove(id);next.run();},()->busy.remove(id))==null)busy.remove(id);
        });
    }
    void fetch(Player p,Consumer<Map<Integer,Home>> callback){
        UUID id=p.getUniqueId();query(p,()->store.list(id),callback);
    }
    void create(Player p,int slot,String name,Runnable after){
        var loc=p.getLocation();UUID id=p.getUniqueId();int cap=max(p);
        var point=new Point(loc.getWorld().getUID(),loc.getX(),loc.getY(),loc.getZ(),loc.getYaw(),loc.getPitch());
        query(p,()->store.create(id,cap,slot,name,point),h->{tell(p,"saved",h.name());after.run();});
    }
    void edit(Player p,Home h,String name,String icon,boolean delete,Consumer<Home> after){
        UUID id=p.getUniqueId();
        query(p,()->store.update(id,h,name,icon,delete),result->{
            tell(p,delete?"deleted":icon==null?"renamed":"icon",result.name());after.accept(result);
        });
    }
    void teleport(Player p,Home expected){
        fetch(p,map->{
            if(!expected.equals(map.get(expected.slot()))){tell(p,"changed","");return;}
            var pt=expected.point();World w=Bukkit.getWorld(pt.world());
            if(w==null){tell(p,"world","");return;}
            var dest=new Location(w,pt.x(),pt.y(),pt.z(),pt.yaw(),pt.pitch());
            if(!w.getWorldBorder().isInside(dest)||p.isDead()||p.isInsideVehicle()){tell(p,"failed","");return;}
            UUID id=p.getUniqueId();busy.add(id);
            try {
                p.teleportAsync(dest,TeleportCause.PLUGIN).whenComplete((ok,error)->{
                    busy.remove(id);
                    later(p,()->{
                        boolean success=error==null&&Boolean.TRUE.equals(ok);
                        if(success)p.setFallDistance(0);
                        tell(p,success?"success":"failed",expected.name());
                    });
                });
            }catch(RuntimeException ex){busy.remove(id);tell(p,"failed","");}
        });
    }
    @Override public boolean onCommand(CommandSender sender,Command cmd,String label,String[] args){
        if(!(sender instanceof Player p)){tell(sender,"player","");return true;}
        if(busy.contains(p.getUniqueId())){tell(p,"busy","");return true;}
        menus.reset(p);
        String key=cmd.getName(),arg=String.join(" ",args).strip();
        if(key.equals("sethome")){
            int n=number(arg);
            if(n==0 || n>100)tell(p,"invalid","");
            else create(p,Math.max(n,0),n<0?arg:"",()->{});
        }else if(key.equals("homegui") || arg.isEmpty()) menus.open(p,key.equals("homegui"));
        else if(key.equals("renamehome") && args.length<2)tell(p,"usage","");
        else fetch(p,map->{
            Home h=find(map,key.equals("renamehome")?args[0]:arg);
            if(h==null){tell(p,"missing","");return;}
            switch(key){
                case "delhome" -> menus.remove(p,h);
                case "renamehome" -> edit(p,h,String.join(" ",Arrays.copyOfRange(args,1,args.length)),null,false,ignored->{});
                default -> teleport(p,h);
            }
        });
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command cmd,String alias,String[] args){return List.of();}
}

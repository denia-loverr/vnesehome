package vn.home;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import static net.kyori.adventure.key.Key.key;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static vn.home.Store.Home;

final class Menus implements Listener {
    private final Homes plugin;
    private final Map<UUID,Object> active=new ConcurrentHashMap<>();
    private record Icon(Material mat,String name,String sprite,String keywords) {}
    private final Map<Material,Icon> catalog=new LinkedHashMap<>();
    private static String normalize(String s){
        return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT),java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}+","").replace('đ','d').replace('_',' ').replace("minecraft:","").strip();
    }
    Menus(Homes plugin) throws java.io.IOException {
        this.plugin=plugin;
        try(var reader=new java.io.BufferedReader(new java.io.InputStreamReader(Objects.requireNonNull(plugin.getResource("icons.tsv")),java.nio.charset.StandardCharsets.UTF_8))){
            for(String row;(row=reader.readLine())!=null;){
                String[] fields=row.split("\t",-1);
                Material mat=Material.matchMaterial(fields[0]);
                if(mat==null||mat.isAir()||!mat.isItem())continue;
                catalog.put(mat,new Icon(mat,fields[1],fields[2],normalize(fields[0]+" "+fields[1])));
            }
        }
    }
    void reset(Player p){active.remove(p.getUniqueId());}
    void open(Player p,boolean gui){new View(p,gui).list(0);}
    void remove(Player p,Home h){new View(p,false).delete(h);}
    private record Prompt(Consumer<String> accept){}
    private static Material icon(Home h){
        Material m=Material.matchMaterial(h.icon());return m==null?Material.WHITE_BED:m;
    }
    private final class View {
        final Player p;
        final boolean gui,sprites;
        int page;
        View(Player p,boolean force){
            this.p=p;int protocol=Integer.MAX_VALUE;
            if(Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) protocol=com.viaversion.viaversion.api.Via.getAPI().getPlayerProtocolVersion(p.getUniqueId()).getVersion();
            gui=force||protocol<771||plugin.getConfig().getBoolean("force-inventory");sprites=protocol>=776;
        }
        Component label(Material mat,String title){
            Icon entry=catalog.get(mat);
            if(!sprites||entry==null||entry.sprite().isEmpty())return text(title).hoverEvent(ItemStack.of(mat).asHoverEvent());
            String atlas=entry.sprite().startsWith("item/")?"items":"blocks";
            return Component.object(ObjectContents.sprite(key("minecraft",atlas),key("minecraft",entry.sprite()))).append(text(" "+title));
        }
        void list(int requested){plugin.fetch(p,homes->render(homes,requested));}
        void render(Map<Integer,Home> homes,int requested){
            int limit=plugin.max(p);
            int total=Math.max(limit,homes.keySet().stream().mapToInt(Integer::intValue).max().orElse(0));
            if(total==0){plugin.tell(p,"limit","");return;}
            int stride=gui?45:12;
            int last=gui?(total-1)/45:total<=3?0:1+(total-4)/stride;
            page=Math.clamp(requested,0,last);
            int first=gui?page*45+1:page==0?1:4+(page-1)*stride;
            int count=Math.min(total-first+1,!gui&&page==0?3:stride);
            var screen=new Screen("Nhà","ɴʜà (Page "+(page+1)+")",Material.WHITE_BED,54,page>0?()->list(page-1):null);
            for(int i=0;i<count;i++){
                int slot=first+i;Home h=homes.get(slot);
                boolean locked=h==null&&(slot>limit||homes.size()>=limit);
                Material mat=h==null?(locked?Material.BARRIER:Material.LIGHT_GRAY_BED):icon(h);
                String title=h==null?"Home "+slot:h.name();
                Runnable action=()->{
                    if(h!=null) manage(h);
                    else if(locked) plugin.tell(p,"limit","");
                    else plugin.create(p,slot,"",()->list(page));
                };
                screen.add(i,mat,title,locked?"Đã đạt giới hạn":h==null?"Lưu vị trí hiện tại":"Quản lý nhà",h==null?text(title,GRAY):label(mat,title),action);
            }
            if(page<last) screen.add(53,Material.ARROW,"xᴇᴍ ᴛʜêᴍ","Xem trang sau",text("Xem thêm"),()->list(page+1));
            screen.show(page==0&&total<4?Math.min(total,4):4,76);
        }
        void manage(Home h){
            var s=new Screen(h.name(),h.name(),icon(h),27,()->list(page));
            s.add(10,Material.ENDER_PEARL,"ᴅịᴄʜ ᴄʜᴜʏểɴ","Về nhà ngay",text("Dịch chuyển"),()->plugin.teleport(p,h));
            s.teleportSlot=10;
            s.add(12,icon(h),"đổɪ ʙɪểᴜ ᴛượɴɢ","Chọn biểu tượng mới",text("Đổi biểu tượng"),()->icons(h));
            s.add(14,Material.NAME_TAG,"đổɪ ᴛêɴ","Đặt tên mới",text("Đổi tên"),()->rename(h));
            s.add(16,Material.BARRIER,"xóᴀ","Xóa vị trí này",text("Xóa",RED),()->delete(h));
            s.show(2,150);
        }
        void delete(Home h){
            var s=new Screen("Xóa "+h.name()+"?","xóᴀ "+h.name()+"?",icon(h),27,()->manage(h));
            s.add(11,Material.LIME_STAINED_GLASS_PANE,"xáᴄ ɴʜậɴ","Xóa nhà này",text("Xác nhận xóa",RED),()->plugin.edit(p,h,null,null,true,ignored->list(page)));
            s.add(15,Material.RED_STAINED_GLASS_PANE,"ʜủʏ","Giữ lại nhà",text("Hủy"),()->manage(h));
            if(gui)s.inv.setItem(13,ItemStack.of(icon(h)));
            s.show(2,130);
        }
        void icons(Home h){icons(h,"",0);}
        void icons(Home h,String query,int index){
            String needle=normalize(query);
            var result=catalog.values().stream().filter(i->i.keywords().contains(needle)).toList();
            int size=gui?45:18;
            int first=index*size;
            String suffix=" (Page "+(index+1)+")";
            Runnable back=()->manage(h);
            var screen=new Screen("Đổi biểu tượng"+suffix,"đổɪ ʙɪểᴜ ᴛượɴɢ"+suffix,icon(h),54,back);
            Consumer<String> search=value->{
                if(value==null||value.equalsIgnoreCase("hủy"))icons(h,query,index);
                else icons(h,value.equals("*")?"":value.strip(),0);
            };
            if(gui){
                screen.add(49,Material.COMPASS,"ᴛìᴍ ᴋɪếᴍ","Tìm theo tên hoặc ID",text("Tìm"),()->{
                    var prompt=new Prompt(search);active.put(p.getUniqueId(),prompt);plugin.tell(p,"search","");
                    p.getScheduler().runDelayed(plugin,t->{if(active.remove(p.getUniqueId(),prompt))icons(h,query,index);},null,600);
                });
            }else{screen.input=search;screen.initial=query;screen.search=true;}
            for(int i=first;i<Math.min(first+size,result.size());i++){
                Icon entry=result.get(i); Material m=entry.mat();
                screen.add(i-first,m,entry.name(),"Chọn biểu tượng",label(m,entry.name()),()->plugin.edit(p,h,null,m.name(),false,this::manage));
            }
            if(result.isEmpty())screen.add(22,Material.BARRIER,"ᴛʀốɴɢ","Xóa bộ lọc",text("Không tìm thấy",RED),()->icons(h));
            if(index>0)screen.add(46,Material.ARROW,"← ᴛʀᴀɴɢ ᴛʀướᴄ","Xem trang trước",text("← Trang trước"),()->icons(h,query,index-1));
            if(!query.isEmpty())screen.add(50,Material.PAPER,"xóᴀ ʟọᴄ","Hiện mọi vật phẩm",text("Xóa lọc"),()->icons(h));
            if(first+size<result.size())screen.add(53,Material.ARROW,"ᴛʀᴀɴɢ sᴀᴜ →","Xem trang sau",text("Trang sau →"),()->icons(h,query,index+1));
            screen.show(3,148);
        }
        void rename(Home h){
            Consumer<String> submit=name->{
                if(name==null||name.equalsIgnoreCase("hủy"))manage(h);
                else plugin.edit(p,h,name,null,false,this::manage);
            };
            if(gui){
                var prompt=new Prompt(submit);active.put(p.getUniqueId(),prompt);plugin.tell(p,"input","");
                p.getScheduler().runDelayed(plugin,t->{
                    if(active.remove(p.getUniqueId(),prompt)){plugin.tell(p,"timeout","");manage(h);}
                },null,600);return;
            }
            var s=new Screen("Đổi tên","",icon(h),27,()->manage(h));
            s.input=submit;s.initial=h.name();s.show(1,240);
        }
        private final class Screen implements InventoryHolder {
            final Inventory inv;
            final String title;
            final Runnable back;
            final Material header;
            final Map<Integer,Runnable> actions=new HashMap<>();
            final List<Component> labels=new ArrayList<>();
            final List<Runnable> buttons=new ArrayList<>();
            Consumer<String> input;
            String initial;
            boolean search;
            int teleportSlot=-1;
            Screen(String title,String guiTitle,Material header,int size,Runnable back){
                this.title=title;this.header=header;this.back=back;
                inv=gui?Bukkit.createInventory(this,size,text(guiTitle,DARK_GRAY)):null;
                if(gui&&back!=null)add(size-9,Material.RED_STAINED_GLASS_PANE,"ǫᴜᴀʏ ʟạɪ","Mở màn hình trước",text("Quay lại"),back);
            }
            public Inventory getInventory(){return inv;}
            Player owner(){return p;}
            void add(int slot,Material mat,String name,String hint,Component label,Runnable action){
                if(gui){
                    var item=ItemStack.of(mat);
                    item.editMeta(meta->{
                        meta.displayName(text(name,TextColor.color(0x74F6B1)).decoration(TextDecoration.ITALIC,false));
                        meta.lore(List.of(text(hint,WHITE).decoration(TextDecoration.ITALIC,false)));
                    });
                    inv.setItem(slot,item);actions.put(slot,action);
                }else{labels.add(label);buttons.add(action);}
            }
            ActionButton button(Component label,int width,Runnable run){
                return ActionButton.builder(label).width(width).action(DialogAction.customClick((response,who)->{
                    if(who!=p||!active.remove(p.getUniqueId(),this))return;
                    String value=run==null&&response!=null?response.getText("name"):null;
                    plugin.later(p,()->{if(run==null)input.accept(value);else run.run();});
                },ClickCallback.Options.builder().uses(1).build())).build();
            }
            void show(int columns,int width){
                if(gui){if(p.openInventory(inv)!=null)active.put(p.getUniqueId(),this);return;}
                var base=DialogBase.builder(text(title)).canCloseWithEscape(true).afterAction(DialogBase.DialogAfterAction.CLOSE)
                    .body(List.of(DialogBody.item(ItemStack.of(header),null,false,false,32,32)));
                var controls=new ArrayList<ActionButton>();
                if(input!=null){
                    base.inputs(List.of(DialogInput.text("name",search?300:width,text(search?"Tên vật phẩm hoặc ID":"Tên mới"),true,initial,search?64:24,null)));
                    controls.add(button(text(search?"Tìm kiếm":"Lưu",GREEN),width,null));
                }
                for(int i=0;i<buttons.size();i++) controls.add(button(labels.get(i),width,buttons.get(i)));
                var exit=back==null?null:button(text("Quay lại"),150,back);
                active.put(p.getUniqueId(),this);
                p.showDialog(Dialog.create(f->f.empty().base(base.build()).type(DialogType.multiAction(controls,exit,columns))));
            }
        }
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder(false) instanceof View.Screen s))return;
        e.setCancelled(true);Player p=s.owner();Runnable action=s.actions.get(e.getRawSlot());
        if(e.getClick()!=ClickType.LEFT||e.getWhoClicked()!=p||action==null||!active.remove(p.getUniqueId(),s))return;
        boolean clickSound=e.getRawSlot()!=s.teleportSlot;
        plugin.later(p,()->{
            if(p.getOpenInventory().getTopInventory().getHolder(false)!=s)return;
            p.closeInventory();
            if(clickSound)plugin.sound(p,"click");
            action.run();
        });
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder(false) instanceof View.Screen)e.setCancelled(true);}
    @EventHandler public void close(InventoryCloseEvent e){
        if(!(e.getInventory().getHolder(false) instanceof View.Screen s))return;
        Player p=s.owner();
        if(active.remove(p.getUniqueId(),s)&&s.back!=null&&e.getReason()==InventoryCloseEvent.Reason.PLAYER)
            plugin.later(p,()->{if(!active.containsKey(p.getUniqueId())&&p.getOpenInventory().getType()==InventoryType.CRAFTING)s.back.run();});
    }
    @EventHandler(priority=EventPriority.LOWEST) public void chat(AsyncChatEvent e){
        Player p=e.getPlayer();UUID id=p.getUniqueId();
        if(active.get(id) instanceof Prompt prompt){
            e.setCancelled(true);String value=PlainTextComponentSerializer.plainText().serialize(e.message()).strip();
            if(active.remove(id,prompt))plugin.later(p,()->prompt.accept.accept(value));
        }
    }
    @EventHandler public void quit(PlayerQuitEvent e){reset(e.getPlayer());}
}

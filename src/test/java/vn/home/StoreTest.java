package vn.home;

import com.zaxxer.hikari.HikariConfig;
import java.util.*;
import org.junit.jupiter.api.*;
import org.sqlite.SQLiteDataSource;
import static org.junit.jupiter.api.Assertions.*;

class StoreTest {
    private Store db;
    private final UUID owner=UUID.randomUUID();
    private final Store.Point point=new Store.Point(UUID.randomUUID(),-12.25,65,28.75,111,-32);
    @BeforeEach void open() throws Exception {
        var source=new SQLiteDataSource();source.setUrl("jdbc:sqlite::memory:");
        var config=new HikariConfig();config.setDataSource(source);config.setMaximumPoolSize(1);
        db=new Store(config,false);
    }
    @AfterEach void close(){db.close();}
    @Test void limitsAndReuse() throws Exception {
        assertEquals(3,Store.limit(3,List.of()));
        assertEquals(12,Store.limit(3,List.of("vnesehome.limit.5","vnesehome.limit.12")));
        assertEquals(100,Store.limit(3,List.of("vnesehome.limit.105")));
        for(int i=1;i<=100;i++)assertEquals(i,db.create(owner,1000,0,"",point).slot());
        assertThrows(Store.Conflict.class,()->db.create(owner,1000,0,"",point));
        var old=db.list(owner).get(7);
        db.update(owner,old,null,null,true);
        assertEquals(7,db.create(owner,100,0,"",point).slot());
        assertThrows(Store.Conflict.class,()->db.update(owner,old,null,null,true));
        assertEquals(100,db.list(owner).size());
    }
    @Test void isolatedAndPersistentEdits() throws Exception {
        var h=db.create(owner,3,2,"Nhà riêng",point);
        assertThrows(Store.Conflict.class,()->db.create(owner,3,0,"NHÀ RIÊNG",point));
        assertThrows(Store.Conflict.class,()->db.create(owner,3,4,"",point));
        assertThrows(Store.Conflict.class,()->db.update(UUID.randomUUID(),h,null,null,true));
        var edited=db.update(owner,h,"Căn cứ","SAND",false);
        assertEquals(edited,Store.find(db.list(owner),"căn cứ"));
        assertEquals(point,Store.find(db.list(owner),"2").point());
        assertEquals("SAND",db.list(owner).get(2).icon());
    }
}

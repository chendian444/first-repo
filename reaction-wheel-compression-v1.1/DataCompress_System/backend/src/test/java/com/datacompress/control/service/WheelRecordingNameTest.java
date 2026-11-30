package com.datacompress.control.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class WheelRecordingNameTest {
    @TempDir Path root;
    @Test void offlineNamesAreShortDistinctAndSurviveRestart() throws Exception {
        String a=UUID.randomUUID().toString(),b=UUID.randomUUID().toString();
        var first=new WheelRecordingService(new ObjectMapper(),root.toString());
        first.begin("sender",a);first.begin("sender",b);first.begin("receiver",a);
        String label=first.name("sender",a);
        assertTrue(label.matches("TX_\\d{8}_\\d{6}_[a-f0-9]{6}"));assertNotEquals(label,first.name("sender",b));
        assertTrue(first.name("receiver",a).startsWith("RX_"));first.close();
        var restarted=new WheelRecordingService(new ObjectMapper(),root.toString());
        assertEquals(label,restarted.name("sender",a));assertEquals(2,restarted.list("sender").size());
        assertTrue(restarted.list("sender").stream().anyMatch(m->label.equals(m.get("name"))));
        assertThrows(IllegalArgumentException.class,()->restarted.name("sender","../../escape"));restarted.close();
    }
    @Test void historyKeepsEveryRecordBeyondThirtyEntries() throws Exception {
        var service=new WheelRecordingService(new ObjectMapper(),root.toString());
        try {for(int i=0;i<35;i++)service.begin("sender",UUID.randomUUID().toString());assertEquals(35,service.list("sender").size());}
        finally{service.close();}
    }

}

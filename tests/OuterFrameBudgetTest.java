package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.CampaignClockAPI;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.campaign.econ.EconomyAPI;
import com.fs.starfarer.campaign.CampaignState;
import com.fs.starfarer.campaign.econ.contract.iter.MultiFrameTask;
import com.fs.starfarer.settings.StarfarerSettings;
import org.json.JSONObject;

import java.nio.file.*;
import java.util.*;

import static data.kaysaar.aotd.tot.scripts.economy.SparseTradeCaptureTest.*;

public class OuterFrameBudgetTest {
    static int day = 12, month = 5;

    static final class Stepper extends AoTDEconomyReachStepper {
        long now;
        int batches, steps, months;
        Stepper() { super(null); }
        @Override long taskTimeNanos() { return now; }
        @Override protected void doEndOfStepStuff(int iteration) { steps++; }
        @Override protected void doEndOfMonthStuff() { months++; }

        void set(String name, Object value) throws Exception {
            var field = AoTDEconomyReachStepper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(this,value);
        }

        Stepper start() throws Exception {
            set("state", State.DOING_TASKS);
            set("elapsed", 0f);
            set("untilNext", 3f);
            set("prevMonth", month);
            set("iterLeft", 2);
            tasks = new ArrayList<>();
            addTask(1, 200_000);
            addTask(30, 200_000);
            addTask(1, 200_000);
            return this;
        }

        void tasksForOverrun() {
            tasks.clear();
            addTask(3, 1_500_000);
        }

        void addTask(int count, long cost) {
            tasks.add(new MultiFrameTask() {
                int left = count;
                public void doNextBatch() { left--; batches++; now += cost; }
                public boolean isDone() { return left == 0; }
                public String getLoggingIdentifier() { return "fixture"; }
            });
        }
    }

    static void testFrame() throws Exception {
        Stepper s = new Stepper().start();
        s.nextFrame(.01f);
        require(s.batches == 1);
        s.now += 16_000_000; // Wall time outside the economy does not replenish its allowance.
        for (int i = 1; i < 10; i++) s.nextFrame(.01f);
        require(s.batches == 5 && s.steps == 0);
        CampaignState.frame++;
        s.nextFrame(.01f);
        require(s.batches == 10);
        s.nextFrame(3f);
        require(s.batches == 32 && s.steps == 1 && s.isDone());

        s = new Stepper().start();
        s.tasksForOverrun();
        for (int i = 0; i < 10; i++) s.nextFrame(0);
        require(s.batches == 1);
        CampaignState.frame++;
        s.nextFrame(0);
        require(s.batches == 2);
    }

    static void deadline(String reason) throws Exception {
        Stepper s = new Stepper().start();
        s.nextFrame(0);
        s.nextFrame(0);
        require(s.batches == 5);
        switch (reason) {
            case "final iteration" -> s.set("iterLeft", 0);
            case "last day" -> day = 31;
            case "rollover" -> month++;
            case "settlement" -> s.set("monthEndRefreshPending", true);
            default -> throw new AssertionError(reason);
        }
        s.nextFrame(0);
        require(s.batches == 32 && s.isDone());
        require(s.months == (reason.equals("settlement") ? 1 : 0));
        require(s.steps == (reason.equals("final iteration") ? 0 : 1));
        day = 12;
        month = 5;
    }

    public static void main(String[] args) throws Exception {
        // Initialize RC10's settings for Economy.<clinit> without starting the graphical game.
        Path settingsFile = Path.of(System.getenv("STARSECTOR_ROOT"),"starsector-core","data","config","settings.json");
        var settings = new JSONObject(Files.readString(settingsFile).replaceAll("(?m)#.*$", ""));
        for (var field : StarfarerSettings.class.getDeclaredFields()) {
            if (field.getType() == JSONObject.class) {
                field.setAccessible(true);
                field.set(null, settings);
            }
        }
        Global.setSettings(mock(SettingsAPI.class, (method,a) -> switch(method) {
            case "getBoolean" -> false;
            case "getInt" -> 0;
            case "getFloat" -> 0f;
            case "getColor" -> java.awt.Color.WHITE;
            default -> null;
        }));
        var clock = mock(CampaignClockAPI.class, (method,a) -> switch(method) {
            case "getDay" -> day;
            case "getMonth" -> month;
            case "getCal" -> new GregorianCalendar(2208, Calendar.MAY, day);
            default -> throw new AssertionError(method);
        });
        var persistent = new HashMap<String,Object>();
        var economy = mock(EconomyAPI.class, (method,a) -> List.of());
        Global.setSector(mock(SectorAPI.class, (method,a) -> switch(method) {
            case "getClock" -> clock;
            case "getPersistentData" -> persistent;
            case "getEconomy" -> economy;
            default -> null;
        }));
        AoTDEconomy.runningPrePlayerEconomy = true;
        testFrame();
        for (String reason : List.of("final iteration","last day","rollover","settlement")) deadline(reason);
        System.out.println("PASS outer frame: 10 substeps share 1 ms, next frame renews it, one indivisible overrun,"
                + " iteration and month deadlines drain all pending tasks");
    }
}

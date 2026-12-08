package data.kaysaar.aotd.tot.scripts.trade.history;

import data.kaysaar.aotd.tot.scripts.economy.AoTDSectorProductionDemandDataUtils;

import java.util.LinkedHashMap;

public class FactionCycleProductionData {
    LinkedHashMap<Integer,FactionProductionData>cyclesOfData = new LinkedHashMap<>();
    String factionId;
    public FactionCycleProductionData(String factionId) {
        this.factionId = factionId;
    }
    public void doEndOfMonth(int month) {
        doEndOfMonth(month, AoTDSectorProductionDemandDataUtils.captureHistory());
    }

    public void doEndOfMonth(int month, AoTDSectorProductionDemandDataUtils.HistoryTotals history) {
        cyclesOfData.put(month, history.row(factionId, month));
    }

    public FactionProductionData getProductionFromMonth(int month){
        if(cyclesOfData.containsKey(month)){
            return cyclesOfData.get(month);
        }
        return null;
    }

}

package com.exchange.coredispatcher.domain;

public enum MatchStatus {
    SUBMITED("SUBMITED"),
    FILLED("FILLED"),
    CANCELED("CANCELED"),
    REJECTED("REJECTED");

    private String enumValue;

    MatchStatus(String enumValue){
        this.enumValue = enumValue;
    }

    @Override
    public String toString(){
        return enumValue;
    }
}

package com.autodialer;

public class SmsItem {
    public final long timestamp;
    public final String body;

    public SmsItem(long timestamp, String body) {
        this.timestamp = timestamp;
        this.body = body;
    }
}

package com.iemr.tbmja.config.database;

import org.springframework.context.ApplicationEvent;

/** Published when MySQL becomes reachable (first ping and every reconnect). */
public class MysqlUpEvent extends ApplicationEvent {
    public MysqlUpEvent(Object source) {
        super(source);
    }
}

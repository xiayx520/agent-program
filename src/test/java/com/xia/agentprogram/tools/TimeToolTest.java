package com.xia.agentprogram.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimeToolTest {

    @Test
    void getCurrentDateTime() {
        TimeTool timeTool = new TimeTool();
        String dateTime = timeTool.getCurrentDateTime();
        System.out.println(dateTime);
        assertNotNull(dateTime);
    }
}
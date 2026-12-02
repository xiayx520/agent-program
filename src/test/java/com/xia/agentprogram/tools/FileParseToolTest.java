package com.xia.agentprogram.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FileParseToolTest {

    @Test
    void parseFile() {
        FileParseTool tool = new FileParseTool();
        String fileName = "test.csv";
        String result = tool.parseFile(fileName);
        System.out.println(result);
        assertNotNull(result);
    }

}
package com.quadient.migration.example.common.utils

import com.quadient.migration.example.common.util.Csv
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path

class CsvTest {


    @TestFactory
    Collection<DynamicTest> test() {
        return ([Tuple.tuple(null, []),
                 Tuple.tuple("", [""]),
                 Tuple.tuple("a,b,c", ["a", "b", "c"]),
                 Tuple.tuple("a,b,", ["a", "b", ""]),
                 Tuple.tuple(",", ["", ""]),
                 Tuple.tuple(",,", ["", "", ""]),
                 Tuple.tuple("\"a\",\"b\",\"c\"", ["a", "b", "c"]),
                 Tuple.tuple("\"a,with,commas\",b", ["a,with,commas", "b"]),
                 Tuple.tuple("\"a,with,commas\"\"inside,quotes\"\"\",b", ["a,with,commas\"inside,quotes\"", "b"]),
                 Tuple.tuple("\"a \"\"quoted\"\" word\",x", ["a \"quoted\" word", "x"]),
                 Tuple.tuple("\"embedded \"\"quotes\"\" and, commas\",end", ["embedded \"quotes\" and, commas", "end"]),
                 Tuple.tuple(" spaced , values ", [" spaced ", " values "]),
                 Tuple.tuple("\"unclosed,field", ["unclosed,field"]),
                 Tuple.tuple("\"\"", [""]),
                 Tuple.tuple("\"\",", ["", ""]),
                 Tuple.tuple("\"\",x", ["", "x"])] as List<Tuple2<String, List<String>>>)
            .collect { input ->
                DynamicTest.dynamicTest(input.v1 ?: "null") {
                    def split = Csv.split(input.v1)
                    Assertions.assertEquals(input.v2, split)
                }
            }
    }

    @TestFactory
    Collection<DynamicTest> serializeRoundTrip() {
        return ["plain", "with,comma", "with \"quote\"", "a\"b", "\"", "both \"quoted\", and comma", ""]
            .collect { value ->
                DynamicTest.dynamicTest("serialize [${value}]") {
                    def line = Csv.serialize(value) + ",next"
                    Assertions.assertEquals([value, "next"], Csv.split(line))
                }
            }
    }

    @Test
    void listWithCommasStaysOneField() {
        def list = ["PO137a - Bekræftelse til advokat, brandforsikring er tegnet - HS, LA og ny SO", "b"]
        def line = "a," + Csv.serialize(list) + ",c"
        Assertions.assertEquals(["a", "[PO137a - Bekræftelse til advokat, brandforsikring er tegnet - HS, LA og ny SO; b]", "c"], Csv.split(line))
    }

    @Test
    void listWithoutSpecialCharsIsUnquoted() {
        Assertions.assertEquals("[foo; bar]", Csv.serialize(["foo", "bar"]))
    }

    @Test
    void decodeUtf8WithoutBom() {
        Assertions.assertEquals("id,vidneerklæring", Csv.decode("id,vidneerklæring".getBytes("UTF-8")))
    }

    @Test
    void decodeUtf8WithBom() {
        Assertions.assertEquals("id,vidneerklæring", Csv.decode("﻿id,vidneerklæring".getBytes("UTF-8")))
    }

    @Test
    void decodeWindows1252() {
        Assertions.assertEquals("id,vidneerklæring", Csv.decode("id,vidneerklæring".getBytes("windows-1252")))
    }

    @Test
    void writtenFileStartsWithBomAndReadsBack(@TempDir Path dir) {
        def path = dir.resolve("out.csv")
        Csv.withCsvWriter(path) { it.writeLine("id,name"); it.writeLine("1,vidneerklæring") }

        def bytes = path.toFile().bytes
        Assertions.assertArrayEquals([0xEF, 0xBB, 0xBF] as byte[], bytes[0..2] as byte[])
        Assertions.assertEquals(["id,name", "1,vidneerklæring"], Csv.readCsvLines(path))
    }
}

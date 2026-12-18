package com.quadient.migration.example.common.util

import com.quadient.migration.service.ContentSummary
import com.quadient.migration.service.ContentText
import com.quadient.migration.service.ContentTextSource

import java.text.Normalizer

class ContentCoverage {
    static List<String> words(String text) {
        if (text == null) return []
        def normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll(/[\u00AD\u200B-\u200D\u2060\uFEFF]/, "")
                .toLowerCase(Locale.ROOT)
        return normalized.split(/[^\p{L}\p{N}]+/).findAll { !it.isEmpty() } as List<String>
    }

    static Result compare(List<String> sourceTexts, List<ContentText> modelTexts) {
        Map<String, Integer> translated = [:]
        Map<String, Integer> traces = [:]
        for (text in modelTexts) {
            def target = text.source in [ContentTextSource.Content, ContentTextSource.Variable, ContentTextSource.AlternateText] ? translated : traces
            words(text.text).each { target.merge(it, 1, Integer::sum) }
        }

        def result = new Result()
        List<String> missingRun = []
        for (sourceText in sourceTexts) {
            for (word in words(sourceText)) {
                result.sourceWords++
                if (consume(translated, word)) {
                    result.translatedWords++
                } else if (consume(traces, word)) {
                    result.tracedWords++
                } else {
                    missingRun.add(word)
                    continue
                }
                flush(missingRun, result)
            }
            flush(missingRun, result)
        }

        result.extraWords = (translated.values().sum(0) as int) + (traces.values().sum(0) as int)
        return result
    }

    static Map<String, Integer> mergeCounts(Collection<ContentSummary> summaries) {
        Map<String, Integer> result = [:]
        summaries.each { summary -> summary.counts.each { key, value -> result.merge(key, value, Integer::sum) } }
        return result
    }

    static String compareCounts(Map<String, Integer> sourceCounts, Map<String, Integer> modelCounts) {
        return sourceCounts.collect { key, expected ->
            def actual = modelCounts.getOrDefault(key, 0)
            def mark = actual == expected ? "" : " !"
            "${key} ${expected}/${actual}${mark}"
        }.join("; ")
    }

    private static boolean consume(Map<String, Integer> words, String word) {
        def count = words.get(word)
        if (count == null) return false
        if (count == 1) words.remove(word) else words.put(word, count - 1)
        return true
    }

    private static void flush(List<String> run, Result result) {
        if (run.isEmpty()) return
        result.missingPhrases.add(run.join(" "))
        run.clear()
    }

    static class Result {
        int sourceWords = 0
        int translatedWords = 0
        int tracedWords = 0
        int extraWords = 0
        List<String> missingPhrases = []

        int getMissingWords() {
            return sourceWords - translatedWords - tracedWords
        }

        String percent(int part) {
            return sourceWords == 0 ? "" : String.format(Locale.ROOT, "%.1f", part * 100.0 / sourceWords)
        }
    }
}

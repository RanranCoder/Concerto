package com.pams.module.knowledge.python;

import com.pams.module.knowledge.service.KnowledgeChunker;
import com.pams.module.knowledge.source.KnowledgeSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class KnowledgeChunkWindows {
    private KnowledgeChunkWindows() {}

    public static List<String> sections(KnowledgeSource.KnowledgeDoc doc) {
        if (doc.sections() == null) return List.of();
        return doc.sections().stream()
                .map(part -> part == null || part.content() == null ? "" : part.content().strip()).toList();
    }

    /** Python returns Unicode code-point offsets into Java's normalized sections. */
    public static List<KnowledgeChunker.ChunkDraft> materialize(KnowledgeSource.KnowledgeDoc doc,
                                                                 List<String> sections,
                                                                 List<List<Integer>> windows) {
        if (windows == null || windows.size() > KnowledgeChunker.MAX_CHUNKS_PER_DOC) {
            throw new IllegalArgumentException("Invalid knowledge window count");
        }
        var drafts = new ArrayList<KnowledgeChunker.ChunkDraft>();
        int part = 0;
        int covered = 0;
        int coveredOffset = 0;
        int lastStart = -1;
        for (var window : windows) {
            if (window == null || window.size() != 3 || window.stream().anyMatch(Objects::isNull)) {
                throw new IllegalArgumentException("Invalid knowledge window");
            }
            int section = window.get(0);
            int start = window.get(1);
            int end = window.get(2);
            while (part < section && part < sections.size() && coveredOffset == sections.get(part).length()) {
                part++;
                covered = 0;
                coveredOffset = 0;
                lastStart = -1;
            }
            if (section != part || section >= sections.size() || start < 0 || start <= lastStart
                    || start > covered || covered - start > KnowledgeChunker.OVERLAP
                    || end <= covered || end - start > KnowledgeChunker.TARGET_MAX) {
                throw new IllegalArgumentException("Invalid knowledge window coverage");
            }
            String content = sections.get(section);
            int from = content.offsetByCodePoints(coveredOffset, start - covered);
            try {
                coveredOffset = content.offsetByCodePoints(coveredOffset, end - covered);
            } catch (IndexOutOfBoundsException ex) {
                throw new IllegalArgumentException("Invalid knowledge window end", ex);
            }
            var source = doc.sections().get(section);
            String title = source.chunkTitle() == null || source.chunkTitle().isBlank()
                    ? doc.title() : source.chunkTitle();
            String text = content.substring(from, coveredOffset).strip();
            if (!text.isEmpty()) drafts.add(new KnowledgeChunker.ChunkDraft(drafts.size(), title, source.path(), text));
            covered = end;
            lastStart = start;
        }
        if (windows.size() < KnowledgeChunker.MAX_CHUNKS_PER_DOC) {
            while (part < sections.size() && coveredOffset == sections.get(part).length()) {
                part++;
                coveredOffset = 0;
            }
            if (part != sections.size()) throw new IllegalArgumentException("Incomplete knowledge windows");
        }
        return drafts;
    }
}

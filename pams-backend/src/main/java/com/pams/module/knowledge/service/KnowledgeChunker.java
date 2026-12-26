package com.pams.module.knowledge.service;

import com.pams.module.knowledge.python.KnowledgeChunkWindows;
import com.pams.module.knowledge.python.LocalKnowledge;
import com.pams.module.knowledge.source.KnowledgeSource;
import org.springframework.stereotype.Component;

import java.util.List;

/** Java validates Python windows before attaching source titles, paths and original text. */
@Component
public class KnowledgeChunker {
    public static final int TARGET_MAX = 500;
    public static final int OVERLAP = 70;
    public static final int MAX_CHUNKS_PER_DOC = 500;

    public List<ChunkDraft> chunk(KnowledgeSource.KnowledgeDoc doc) {
        try (var local = new LocalKnowledge()) {
            return chunk(doc, local);
        }
    }

    List<ChunkDraft> chunk(KnowledgeSource.KnowledgeDoc doc, LocalKnowledge local) {
        if (doc == null) return List.of();
        var sections = KnowledgeChunkWindows.sections(doc);
        if (sections.isEmpty()) return List.of();
        return KnowledgeChunkWindows.materialize(doc, sections, local.chunks(sections));
    }

    public record ChunkDraft(int seq, String title, String path, String content) {}
}

package com.shi.apigw.portal.wiki;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * llm-wiki BM25 검색 (reference wikictl.py search 를 옮김).
 *
 * <ul>
 *   <li>필드 가중치: title×3 · aliases×3 · summary×2 · tags · slug · body</li>
 *   <li>k1=1.2, b=0.75. 질문 토큰은 중복을 뺀다.</li>
 *   <li>색인은 메모리에 두고, 페이지가 바뀌면 {@link #invalidate()} 로 버린 뒤 다음 검색 때 다시 만든다.
 *       페이지 수가 수백 개 수준이라 통째로 다시 만들어도 가볍다.</li>
 * </ul>
 */
@Component
public class WikiSearch {

    static final double K1 = 1.2;
    static final double B = 0.75;

    private final WikiPageRepository pages;
    private volatile Index index;

    public WikiSearch(WikiPageRepository pages) {
        this.pages = pages;
    }

    /**
     * 페이지 저장 · 삭제 뒤에 부른다. 트랜잭션 안이면 끝난 뒤(커밋 · 롤백)에도 한 번 더 버린다 —
     * 커밋 전에 다른 요청이 옛 내용으로 색인을 다시 만들어 두는 일을 막는다.
     */
    public void invalidate() {
        index = null;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    index = null;
                }
            });
        }
    }

    /**
     * @param score   BM25 점수
     * @param snippet 질문 토큰이 가장 많이 든 본문 한 줄
     * @param matched 이 페이지에 있는 질문 토큰 수 (중복 제외)
     * @param terms   질문 토큰 수 (중복 제외) — matched / terms 로 질문을 얼마나 덮는지 본다
     */
    public record Hit(String slug, String type, String title, String summary, String status, double score, String snippet,
                      int matched, int terms) {
    }

    @Transactional(readOnly = true)
    public List<Hit> search(String query, int limit) {
        return search(index(), query, limit);
    }

    static List<Hit> search(Index idx, String query, int limit) {
        List<String> q = new ArrayList<>(new LinkedHashSet<>(WikiText.tokenize(query)));
        if (q.isEmpty() || idx.docs.isEmpty()) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        for (Doc d : idx.docs) {
            double score = 0;
            int matched = 0;
            for (String t : q) {
                Double tf = d.tf.get(t);
                if (tf == null) {
                    continue;
                }
                matched++;
                int df = idx.df.getOrDefault(t, 0);
                double idf = Math.log(1 + (idx.docs.size() - df + 0.5) / (df + 0.5));
                score += idf * tf * (K1 + 1) / (tf + K1 * (1 - B + B * d.length / idx.avgLength));
            }
            if (score > 0) {
                hits.add(new Hit(d.slug, d.type, d.title, d.summary, d.status, score, snippet(d.body, q), matched, q.size()));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::slug));
        return hits.size() > limit ? List.copyOf(hits.subList(0, limit)) : List.copyOf(hits);
    }

    private Index index() {
        Index idx = index;
        if (idx == null) {
            synchronized (this) {
                idx = index;
                if (idx == null) {
                    idx = build(pages.findAll());
                    index = idx;
                }
            }
        }
        return idx;
    }

    static Index build(List<WikiPage> all) {
        List<Doc> docs = new ArrayList<>();
        Map<String, Integer> df = new HashMap<>();
        double total = 0;
        for (WikiPage p : all) {
            Map<String, Double> tf = new HashMap<>();
            double len = 0;
            len += add(tf, p.getTitle(), 3);
            len += add(tf, String.join(" ", p.aliasList()), 3);
            len += add(tf, p.getSummary(), 2);
            len += add(tf, String.join(" ", p.tagList()), 1);
            len += add(tf, p.getSlug().replace('-', ' '), 1);
            len += add(tf, p.getBody(), 1);
            for (String t : tf.keySet()) {
                df.merge(t, 1, Integer::sum);
            }
            total += len;
            docs.add(new Doc(p.getSlug(), p.getType(), p.getTitle(), p.getSummary(), p.getStatus(), p.getBody(), tf,
                    Math.max(len, 1)));
        }
        return new Index(List.copyOf(docs), df, docs.isEmpty() ? 1 : Math.max(total / docs.size(), 1));
    }

    private static double add(Map<String, Double> tf, String text, double weight) {
        List<String> tokens = WikiText.tokenize(text);
        for (String t : tokens) {
            tf.merge(t, weight, Double::sum);
        }
        return tokens.size() * weight;
    }

    static String snippet(String body, List<String> q) {
        if (body == null || body.isBlank()) {
            return "";
        }
        Set<String> qs = Set.copyOf(q);
        String best = "";
        int bestHits = -1;
        for (String line : body.split("\n")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("[^")) {
                continue;
            }
            int hits = 0;
            for (String t : WikiText.tokenize(l)) {
                if (qs.contains(t)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                best = l;
                bestHits = hits;
            }
        }
        return best.length() > 160 ? best.substring(0, 160) + "…" : best;
    }

    record Doc(String slug, String type, String title, String summary, String status, String body, Map<String, Double> tf,
               double length) {
    }

    record Index(List<Doc> docs, Map<String, Integer> df, double avgLength) {
    }
}

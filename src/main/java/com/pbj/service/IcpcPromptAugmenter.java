package com.pbj.service;

import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic ICPC-oriented hints from statement text (regex + keywords).
 * No extra LLM calls — improves testcase/code quality at the same think level and latency budget.
 */
@Service
public class IcpcPromptAugmenter {

    private static final Pattern POW10 = Pattern.compile(
            "10\\^(\\d+)|10\\s*\\^\\s*(\\d+)|1e\\+?(\\d+)",
            Pattern.CASE_INSENSITIVE);

    public String augmentForTestcases(String problemText) {
        if (problemText == null || problemText.isBlank()) {
            return "";
        }
        String lower = problemText.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(600);
        sb.append("\n--- ICPC ENGINE HINTS (auto; no extra model round-trip) ---\n");

        Set<Integer> exps = extractPow10Exponents(problemText);
        if (!exps.isEmpty()) {
            int max = exps.stream().mapToInt(i -> i).max().orElse(0);
            sb.append("- Scale: text references 10^ up to ~10^").append(max)
                    .append("; include boundary max and stress near that order within size limits.\n");
            if (max >= 5) {
                sb.append("- Include adversarial stress that separates optimal vs O(N^2) (or worse) where statement allows large N.\n");
            }
        }

        if (containsAny(lower, "tree", "forest", "lca", "lowest common", "ancestor", "rooted")) {
            sb.append("- Tree: path, star, deep chain vs balanced; subtree aggregates.\n");
        }
        if (containsAny(lower, "directed", "dag", "topological", "strongly connected", "scc")) {
            sb.append("- Directed graphs: DAG vs cycles, reachability traps.\n");
        }
        if (containsAny(lower, "undirected", "bipartite", "matching")) {
            sb.append("- Graph structure: odd cycles, complete bipartite corners.\n");
        }
        if (containsAny(lower, "query", "queries", "q ", " q\n")) {
            sb.append("- Many queries: worst-case interleaving; batch vs online pitfalls.\n");
        }
        if (containsAny(lower, "modulo", " mod ", "109 + 7", "10^9+7", "998244353", "1e9+7")) {
            sb.append("- Modular: negative modulo, overflow before mod, mod = 1 edge case.\n");
        }
        if (containsAny(lower, "xor", "bitwise", "bitmask", "parity")) {
            sb.append("- Bits/XOR: powers of two, all-ones masks, cancellation patterns.\n");
        }
        if (containsAny(lower, "string", "substring", "subsequence", "palindrome", "prefix", "suffix")) {
            sb.append("- Strings: all same char, length 1, ambiguous borders / Z/KMP traps.\n");
        }
        if (containsAny(lower, "geometry", "convex", "polygon", "coordinate")) {
            sb.append("- Geometry: collinear, duplicate points, axis extremes.\n");
        }
        if (containsAny(lower, "dynamic programming", " dp ", "knapsack")) {
            sb.append("- DP: small instances where greedy looks tempting but fails.\n");
        }
        if (containsAny(lower, "segment tree", "fenwick", "lazy", "sparse table")) {
            sb.append("- DS: heavy updates + queries; boundary indices 0/1-based.\n");
        }
        if (containsAny(lower, "interactive")) {
            sb.append("- Interactive: flush after queries; exact protocol.\n");
        }

        sb.append("- ICPC: mix independent corners + 2 strong stress tests for TLE separation.\n");
        return sb.toString();
    }

    public String augmentForCode(String title,
                                 String description,
                                 String inputFormat,
                                 String outputFormat,
                                 String constraints) {
        StringBuilder corpus = new StringBuilder();
        if (title != null) {
            corpus.append(title).append('\n');
        }
        if (description != null) {
            corpus.append(description).append('\n');
        }
        if (constraints != null) {
            corpus.append(constraints).append('\n');
        }
        if (inputFormat != null) {
            corpus.append(inputFormat).append('\n');
        }
        if (outputFormat != null) {
            corpus.append(outputFormat);
        }
        String text = corpus.toString();
        if (text.isBlank()) {
            return "";
        }
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(500);
        sb.append("\n--- ICPC ENGINE HINTS (for your implementation; auto) ---\n");

        Set<Integer> exps = extractPow10Exponents(text);
        if (!exps.isEmpty()) {
            int max = exps.stream().mapToInt(i -> i).max().orElse(0);
            sb.append("- Target asymptotics must match N (or N,M,Q) ~ 10^").append(max).append(" per statement.\n");
        }
        if (containsAny(lower, "1-indexed", "1 based", "one-based")) {
            sb.append("- Indexing: statement may be 1-based; align loops and array size.\n");
        }
        if (containsAny(lower, "0-indexed", "0 based", "zero-based")) {
            sb.append("- Indexing: 0-based; watch off-by-one vs samples.\n");
        }
        if (containsAny(lower, "tree", "lca")) {
            sb.append("- Trees: adjacency list, parent/depth, careful stack size / recursion limits.\n");
        }
        if (containsAny(lower, "modulo", "10^9+7", "998244353")) {
            sb.append("- Use 64-bit before mod; (a-b)%mod with non-negative normalization.\n");
        }
        if (containsAny(lower, " multiset", "duplicate", "equal elements")) {
            sb.append("- Duplicates: counting with multiplicity vs distinct.\n");
        }
        if (containsAny(lower, "long long", "64-bit") || exps.stream().anyMatch(e -> e >= 9)) {
            sb.append("- Values may exceed 32-bit; use 64-bit integers where needed.\n");
        }
        sb.append("- Match I/O format exactly; no extra debug output.\n");
        return sb.toString();
    }

    /**
     * Prepended to the TLE prompt when the judge still accepted the previous AI attempt (too fast).
     */
    public String tleJudgeRetryPrefix(String title, String description, String constraints) {
        StringBuilder corpus = new StringBuilder();
        if (title != null) {
            corpus.append(title).append('\n');
        }
        if (description != null) {
            corpus.append(description).append('\n');
        }
        if (constraints != null) {
            corpus.append(constraints);
        }
        String t = corpus.toString().toLowerCase(Locale.ROOT);

        StringBuilder sb = new StringBuilder(1200);
        sb.append("CRITICAL JUDGE FEEDBACK: Your previous program was ACCEPTED on ALL testcases — it is too fast.\n");
        sb.append("You must output a NEW solution (same I/O format) that times out on large inputs within the stated limits.\n\n");

        if (containsAny(t, "shortest", "đường", "path", "dijkstra", "graph", "cạnh", "edge", "vertex", "node", "đỉnh",
                "weight", "trọng số", "sssp", "s-t")) {
            sb.append("THIS IS A GRAPH / SHORTEST-PATH STYLE TASK. YOU MUST:\n");
            sb.append("- Implement Bellman–Ford only: outer loop EXACTLY n iterations; each iteration scans EVERY edge once and relaxes.\n");
            sb.append("- Do NOT use priority_queue, set/multiset heaps, Dijkstra, 0-1 BFS, or SPFA with a queue.\n");
            sb.append("- Do NOT add 'if no relaxation this round, break' — always run all n rounds over all edges.\n");
            sb.append("- Use 64-bit distances if weights can be up to 1e12.\n\n");
        } else if (containsAny(t, "query", "queries", "q ", "q\n")) {
            sb.append("Use a naive per-query O(N) (or O(N*M)) scan while Q and N are at max constraint — no segment tree / Fenwick if that makes it fast enough to pass.\n\n");
        } else {
            sb.append("Replace the core algorithm with a strictly worse asymptotic approach (one Big-O tier above optimal), without early exits that skip the heavy nested loops.\n\n");
        }
        return sb.toString();
    }

    private static Set<Integer> extractPow10Exponents(String t) {
        Set<Integer> out = new LinkedHashSet<>();
        Matcher m = POW10.matcher(t);
        while (m.find()) {
            for (int g = 1; g <= m.groupCount(); g++) {
                String s = m.group(g);
                if (s != null && !s.isEmpty()) {
                    try {
                        out.add(Integer.parseInt(s.trim()));
                    } catch (NumberFormatException ignored) {
                        // skip
                    }
                }
            }
        }
        return out;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }
}

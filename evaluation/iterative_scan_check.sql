-- Does a filtered vector search need hnsw.iterative_scan on pgvector 0.8? (DESIGN.md 9.2)
-- 5,000 random frames belong to one user, 5 to another; search as the second user with
-- the HNSW index path forced. Run against videosearch_test; everything is rolled back.
-- Usage: psql -h 127.0.0.1 -U postgres -d videosearch_test -q -f evaluation/iterative_scan_check.sql
\pset footer off
\timing off
SELECT setseed(0.42);
BEGIN;
INSERT INTO users (id, name, email, password_hash) VALUES
  (1, 'Ben', 'ben@demo', 'x'), (2, 'Asha', 'asha@demo', 'x');
INSERT INTO videos (id, owner_id, title) VALUES (1, 1, 'Ben video'), (2, 2, 'Asha video');
INSERT INTO frames (video_id, start_sec, end_sec, thumbnail_path, embedding)
SELECT CASE WHEN g <= 5000 THEN 1 ELSE 2 END, g, g + 1, 't.jpg',
       (SELECT array_agg(random() - 0.5)::vector(768) FROM generate_series(1, 768) WHERE g > 0)
FROM generate_series(1, 5005) g;
ANALYZE frames;
ANALYZE videos;
SELECT (SELECT array_agg(random() - 0.5)::vector(768) FROM generate_series(1, 768))::text AS qv \gset

-- The repository's query, as a prepared statement like JDBC sends it ($1 = query, $2 = user).
PREPARE search(vector, bigint) AS
  SELECT f.id FROM frames f JOIN videos v ON v.id = f.video_id
  WHERE v.owner_id = $2 ORDER BY f.embedding <=> $1 LIMIT 10;
SET LOCAL plan_cache_mode = force_generic_plan;
SET LOCAL hnsw.ef_search = 200;

\echo '== 1. Plan the planner picks for the generic query (any user) =='
EXPLAIN (COSTS OFF) EXECUTE search(:'qv', 2);

\echo '== 2. When the index IS used, how many of Asha''s 5 frames come back? =='
SET LOCAL enable_seqscan = off;
SET LOCAL enable_hashjoin = off;
SET LOCAL enable_sort = off;
SET LOCAL hnsw.iterative_scan = off;
\pset footer on
\pset tuples_only on
EXPLAIN (COSTS OFF) EXECUTE search(:'qv', 2);
\echo '-- iterative_scan = off: rows returned for Asha'
EXECUTE search(:'qv', 2);
SET LOCAL hnsw.iterative_scan = strict_order;
\echo '-- iterative_scan = strict_order: rows returned for Asha'
EXECUTE search(:'qv', 2);
ROLLBACK;
\pset tuples_only off
SELECT (SELECT count(*) FROM users) AS users_after, (SELECT count(*) FROM frames) AS frames_after;
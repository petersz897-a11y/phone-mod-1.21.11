-- Indexes for the periodic cleanup job (maintenance/CleanupJob): old friend requests and call rows left open.
CREATE INDEX idx_friend_requests_created ON friend_requests (created_at);
CREATE INDEX idx_calls_status ON calls (status, created_at);

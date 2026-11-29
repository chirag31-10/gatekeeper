CREATE TABLE orders (
    id UUID PRIMARY KEY,
    organization_id BIGINT NOT NULL CHECK (organization_id > 0),
    product_id TEXT NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX orders_by_tenant_and_creation ON orders (organization_id, created_at, id);

ALTER TABLE api_routes ADD COLUMN authentication_required BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE route_allowed_roles (
    route_pk BIGINT NOT NULL REFERENCES api_routes (id) ON DELETE CASCADE,
    role_name VARCHAR(50) NOT NULL REFERENCES roles (name),
    PRIMARY KEY (route_pk, role_name)
);

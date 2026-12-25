CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE users (
  id uuid PRIMARY KEY,
  email varchar(200) NOT NULL UNIQUE,
  password_hash varchar(100) NOT NULL,
  name varchar(120) NOT NULL,
  role varchar(20) NOT NULL CHECK (role IN ('CUSTOMER','RESTAURANT','RIDER','ADMIN')),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE customers (
  id uuid PRIMARY KEY REFERENCES users,
  location geography(Point,4326)
);
CREATE TABLE restaurants (
  id uuid PRIMARY KEY REFERENCES users,
  location geography(Point,4326) NOT NULL,
  is_open boolean NOT NULL DEFAULT true
);
CREATE TABLE menu_items (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  restaurant_id uuid NOT NULL REFERENCES restaurants,
  name varchar(120) NOT NULL,
  price numeric(10,2) NOT NULL CHECK (price > 0),
  available boolean NOT NULL DEFAULT true,
  UNIQUE (restaurant_id, name)
);
CREATE TABLE riders (
  id uuid PRIMARY KEY REFERENCES users,
  capacity int NOT NULL CHECK (capacity BETWEEN 1 AND 10),
  active_load int NOT NULL DEFAULT 0,
  CONSTRAINT rider_load_within_capacity CHECK (active_load >= 0 AND active_load <= capacity)
);
CREATE TABLE rider_locations (
  rider_id uuid PRIMARY KEY REFERENCES riders,
  location geography(Point,4326) NOT NULL,
  speed_kmh double precision,
  last_seen_at timestamptz NOT NULL
);
CREATE INDEX rider_locations_gix ON rider_locations USING gist (location);

CREATE TABLE orders (
  id uuid PRIMARY KEY,
  customer_id uuid NOT NULL REFERENCES customers,
  restaurant_id uuid NOT NULL REFERENCES restaurants,
  rider_id uuid REFERENCES riders,
  status varchar(20) NOT NULL CHECK (status IN ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED')),
  payment_status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING','PAID','FAILED','REFUND_PENDING')),
  total numeric(12,2) NOT NULL CHECK (total > 0),
  delivery_location geography(Point,4326) NOT NULL,
  idempotency_key varchar(100) NOT NULL,
  request_hash char(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  paid_at timestamptz,
  accepted_at timestamptz,
  ready_at timestamptz,
  assigned_at timestamptz,
  picked_up_at timestamptz,
  delivered_at timestamptz,
  cancelled_at timestamptz,
  UNIQUE (customer_id, idempotency_key)
);
CREATE INDEX orders_customer_idx ON orders (customer_id, created_at DESC);
CREATE INDEX orders_restaurant_idx ON orders (restaurant_id, status);
CREATE INDEX orders_rider_idx ON orders (rider_id) WHERE status IN ('READY','PICKED_UP');

CREATE TABLE order_items (
  id bigserial PRIMARY KEY,
  order_id uuid NOT NULL REFERENCES orders,
  menu_item_id uuid NOT NULL REFERENCES menu_items,
  name varchar(120) NOT NULL,
  quantity int NOT NULL CHECK (quantity BETWEEN 1 AND 50),
  unit_price numeric(10,2) NOT NULL
);
CREATE INDEX order_items_order_idx ON order_items (order_id);

CREATE TABLE dispatch_jobs (
  id bigserial PRIMARY KEY,
  order_id uuid NOT NULL UNIQUE REFERENCES orders,
  status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','RUNNING','COMPLETED','FAILED','CANCELLED')),
  run_at timestamptz NOT NULL DEFAULT now(),
  attempts int NOT NULL DEFAULT 0,
  failures int NOT NULL DEFAULT 0,
  locked_until timestamptz,
  last_error varchar(500),
  completed_at timestamptz
);
CREATE INDEX dispatch_jobs_due_idx ON dispatch_jobs (status, run_at);

CREATE TABLE rider_offers (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  order_id uuid NOT NULL REFERENCES orders,
  rider_id uuid NOT NULL REFERENCES riders,
  status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','ACCEPTED','REJECTED','EXPIRED','CANCELLED')),
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  responded_at timestamptz
);
-- At most one live offer or assignment per order, whatever the application does.
CREATE UNIQUE INDEX one_live_offer_per_order ON rider_offers (order_id) WHERE status IN ('PENDING','ACCEPTED');
CREATE INDEX rider_offers_rider_idx ON rider_offers (rider_id, status);
CREATE INDEX rider_offers_expiry_idx ON rider_offers (expires_at) WHERE status = 'PENDING';

CREATE TABLE webhook_events (
  event_id varchar(100) PRIMARY KEY,
  type varchar(60) NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE payments (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  order_id uuid NOT NULL UNIQUE REFERENCES orders,
  event_id varchar(100) NOT NULL REFERENCES webhook_events,
  amount numeric(12,2) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE delay_classifications (
  id bigserial PRIMARY KEY,
  order_id uuid NOT NULL REFERENCES orders,
  category varchar(40) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX delay_classifications_idx ON delay_classifications (category, created_at);

# Submission Screenshot Guide

Capture the following 6 screenshots for final evaluation and portfolio presentation. **Redact or crop out all secrets** (JWT tokens, database credentials, `PAYMENT_WEBHOOK_SECRET`, and `ADMIN_PASSWORD`) before submitting.

## 1. Swagger UI — Available API Groups
- **URL:** `https://tomato-live-api-30yc.onrender.com/docs` (or `http://localhost:8080/docs`)
- **What to capture:** Full Swagger UI page showing `auth-controller`, `restaurant-controller`, `order-controller`, `rider-controller`, `offer-controller`, `payment-webhook-controller`, `tracking-controller`, `support-controller`, and `admin-controller`.
- **Hide:** Any bearer token pasted into the **Authorize** modal.

## 2. Successful Login Response (JWT Hidden)
- **Endpoint:** `POST /api/auth/login`
- **What to capture:** HTTP `200 OK` response showing `id`, `role`, and a **masked/blurred** `token` value.
- **Hide:** The full JWT string (`token`) and password in the request body.

## 3. Successful Rider Location Update
- **Endpoint:** `POST /api/riders/{id}/location` with body `{"lat": 16.5, "lng": 80.6}`
- **What to capture:** HTTP `204 No Content` response in Swagger UI or PowerShell.
- **Hide:** The `Authorization: Bearer ...` header.

## 4. Rider Online Status Response
- **Endpoint:** `GET /api/riders/{id}`
- **What to capture:** HTTP `200 OK` JSON response showing `"online": true`, `"lastSeenAt"`, `"lat"`, and `"lng"`.
- **Hide:** The `Authorization: Bearer ...` header.

## 5. Render Deployment — Live Status
- **URL:** Render Dashboard -> `tomato-live` Web Service
- **What to capture:** Service status showing **Live** with the recent Docker build/deploy log and service URL `https://tomato-live-api-30yc.onrender.com`.
- **Hide:** The **Environment** tab values (`DATABASE_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `ADMIN_PASSWORD`).

## 6. Successful Test & Build Result
- **Command:** `mvn verify`
- **What to capture:** Terminal output showing `Tests run: 4, Failures: 0` (Surefire), `Tests run: 13, Failures: 0` (Failsafe), and `BUILD SUCCESS`.
- **Hide:** Any local `.env` or password prompts if visible in scrollback.

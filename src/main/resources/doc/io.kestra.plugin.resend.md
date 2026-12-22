# How to use the Resend plugin

Send transactional email from Kestra flows using the Resend API.

## Authentication

Set `apiKey` to your Resend API key (found in the Resend dashboard under API Keys). Store it in a [secret](https://kestra.io/docs/concepts/secret).

## Tasks

`email.Send` sends an email as a step within a flow. Set `from`, `to`, and `subject`, then provide the body via `html` for HTML content or `text` for plain text. Optional fields include `cc`, `bcc`, and `replyTo`.

`email.Get` retrieves an email by its ID, including its metadata, content, and latest delivery status. Set `emailId` to the ID, for example `{{ outputs.send_email.id }}`, a webhook `email_id`, or a flow input. It works for emails sent through the API only (outbound), not received emails. The `lastEvent` output is one of `scheduled`, `queued`, `sent`, `delivered`, `delivery_delayed`, `bounced`, `failed`, `suppressed`, `canceled`, `complained`, `opened`, or `clicked`.

`domain.Create` provisions a new sending domain in Resend — set `name` to the domain name and `apiKey` to authenticate. Use it in flows that manage Resend account configuration.

## Proxy

All tasks accept an optional `proxy`. Set `type` explicitly to `HTTP` (or `SOCKS` without credentials); it defaults to `DIRECT`, which is rejected when `address` is set. Basic authentication is only supported for `HTTP` proxies. Without `proxy`, the task connects directly and does not apply Kestra's global proxy settings (standard JVM proxy settings such as `-Dhttps.proxyHost` still apply).

```yaml
proxy:
  type: HTTP
  address: proxy.example.com
  port: 3128
  username: "{{ secret('PROXY_USERNAME') }}"
  password: "{{ secret('PROXY_PASSWORD') }}"
```

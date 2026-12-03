'use strict';

const crypto = require('node:crypto');

const SECRET_ID = /^[a-z][a-z0-9-]{0,254}$/;
const VALUE_LIMIT = 64 * 1024;

function keyDigest(key) {
  if (!key || typeof key !== 'object') throw new TypeError('vault key is required');
  const values = [key.subjectUid ?? key.airiUserId, key.serverProjectId ?? key.projectId, key.providerId, key.connectionId];
  if (!values.every((value) => typeof value === 'string' && value.length > 0 && value.length <= 128)) {
    throw new TypeError('vault key is invalid');
  }
  const canonical = values.map((value) => `${value.length}:${value}`).join('|');
  return crypto.createHash('sha256').update(canonical, 'utf8').digest('hex');
}

function secretName(projectId, digest) {
  if (typeof projectId !== 'string' || !/^[a-z][a-z0-9-]{4,61}[a-z0-9]$/.test(projectId)) {
    throw new TypeError('GCP project id is invalid');
  }
  if (!/^[a-f0-9]{64}$/.test(digest)) throw new TypeError('vault digest is invalid');
  return `projects/${projectId}/secrets/airi-${digest}`;
}

/**
 * Google Secret Manager implementation for SERVER_VAULT.
 * Values never appear in logs or metadata. Each write creates a new version; clear deletes
 * the secret resource. The injected client shape also makes all behavior deterministic in tests.
 */
class GcpSecretVault {
  constructor({ projectId, client } = {}) {
    if (!projectId) throw new TypeError('Secret Vault requires a GCP project id');
    if (!client || typeof client.createSecret !== 'function' || typeof client.addSecretVersion !== 'function' ||
        typeof client.accessSecretVersion !== 'function' || typeof client.deleteSecret !== 'function') {
      throw new TypeError('Secret Vault requires a Secret Manager client');
    }
    this.projectId = projectId;
    this.client = client;
  }

  _name(key) { return secretName(this.projectId, keyDigest(key)); }

  async put(key, value) {
    if (!(typeof value === 'string' || Buffer.isBuffer(value)) || value.length === 0 || value.length > VALUE_LIMIT) {
      throw new TypeError('vault value is invalid');
    }
    const name = this._name(key);
    const parent = `projects/${this.projectId}`;
    try {
      await this.client.createSecret({ parent, secretId: name.slice(name.lastIndexOf('/') + 1), secret: {
        replication: { automatic: {} },
        labels: { managed_by: 'airi', purpose: 'connector-credential' },
      }});
    } catch (error) {
      const code = error && (error.code || error.status);
      if (code !== 6 && code !== 'ALREADY_EXISTS') throw error;
    }
    await this.client.addSecretVersion({ parent: name, payload: { data: Buffer.from(value) } });
    return { ok: true, nameDigest: keyDigest(key) };
  }

  async get(key) {
    const name = `${this._name(key)}/versions/latest`;
    try {
      const [result] = await this.client.accessSecretVersion({ name });
      const data = result && result.payload && result.payload.data;
      if (data === undefined || data === null) return null;
      return Buffer.isBuffer(data) ? Buffer.from(data) : Buffer.from(data);
    } catch (error) {
      const code = error && (error.code || error.status);
      if (code === 5 || code === 'NOT_FOUND') return null;
      throw error;
    }
  }

  async clear(key) {
    const name = this._name(key);
    try {
      await this.client.deleteSecret({ name });
    } catch (error) {
      const code = error && (error.code || error.status);
      if (code !== 5 && code !== 'NOT_FOUND') throw error;
    }
    return { ok: true };
  }
}

function createGcpSecretVault({ projectId, client } = {}) {
  if (client) return new GcpSecretVault({ projectId, client });
  const { SecretManagerServiceClient } = require('@google-cloud/secret-manager');
  return new GcpSecretVault({ projectId, client: new SecretManagerServiceClient() });
}

module.exports = { GcpSecretVault, createGcpSecretVault, keyDigest, secretName };

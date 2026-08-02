const API_URL = process.env.NEXT_PUBLIC_API_URL ?? 'http://localhost:3001';

export type DocumentStatus = 'processing' | 'ready' | 'failed';
export type DocumentSourceType = 'pdf' | 'url';

export interface DocumentSummary {
  id: string;
  filename: string;
  status: DocumentStatus;
  pageCount: number | null;
  uploadedAt: string;
  collectionId?: string | null;
  sourceType: DocumentSourceType;
  sourceUrl: string | null;
}

export interface DocumentDetail extends DocumentSummary {
  errorReason: string | null;
}

export interface CollectionSummary {
  id: string;
  name: string;
  createdAt: string;
  documentCount: number;
}

export interface CollectionDetail extends CollectionSummary {
  documents: DocumentSummary[];
}

export interface Citation {
  documentId: string;
  filename: string;
  pageNumber: number;
  snippet: string;
}

export interface AskResponse {
  answer: string;
  citations: Citation[];
  followUpQuestions: string[];
}

export interface ChatResponse extends AskResponse {
  standaloneQuestion: string;
}

async function handleResponse<T>(res: Response): Promise<T> {
  if (!res.ok) {
    // The backend returns { message, statusCode } on validation/HTTP errors -
    // surface that message instead of a generic "request failed".
    const body = await res.json().catch(() => null);
    const message = body?.message ?? `Request failed with status ${res.status}`;
    throw new Error(Array.isArray(message) ? message.join(', ') : message);
  }
  return res.json() as Promise<T>;
}

export async function listDocuments(): Promise<DocumentSummary[]> {
  const res = await fetch(`${API_URL}/documents`, { cache: 'no-store' });
  return handleResponse(res);
}

export async function uploadDocument(file: File): Promise<DocumentSummary> {
  const formData = new FormData();
  formData.append('file', file);
  const res = await fetch(`${API_URL}/documents/upload`, {
    method: 'POST',
    body: formData,
  });
  return handleResponse(res);
}

export async function uploadUrl(url: string): Promise<DocumentSummary> {
  const res = await fetch(`${API_URL}/documents/upload-url`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ url }),
  });
  return handleResponse(res);
}

export async function getDocumentStatus(id: string): Promise<DocumentDetail> {
  const res = await fetch(`${API_URL}/documents/${id}/status`, { cache: 'no-store' });
  return handleResponse(res);
}

export function documentFileUrl(documentId: string): string {
  return `${API_URL}/documents/${documentId}/file`;
}

export async function chatWithDocument(documentId: string, sessionId: string, question: string): Promise<ChatResponse> {
  const res = await fetch(`${API_URL}/documents/${documentId}/chat`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ sessionId, question }),
  });
  return handleResponse(res);
}

export async function listCollections(): Promise<CollectionSummary[]> {
  const res = await fetch(`${API_URL}/collections`, { cache: 'no-store' });
  return handleResponse(res);
}

export async function createCollection(name: string): Promise<CollectionSummary> {
  const res = await fetch(`${API_URL}/collections`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name }),
  });
  return handleResponse(res);
}

export async function getCollection(id: string): Promise<CollectionDetail> {
  const res = await fetch(`${API_URL}/collections/${id}`, { cache: 'no-store' });
  return handleResponse(res);
}

export async function uploadToCollection(collectionId: string, file: File): Promise<DocumentSummary> {
  const formData = new FormData();
  formData.append('file', file);
  const res = await fetch(`${API_URL}/collections/${collectionId}/upload`, {
    method: 'POST',
    body: formData,
  });
  return handleResponse(res);
}

export async function uploadUrlToCollection(collectionId: string, url: string): Promise<DocumentSummary> {
  const res = await fetch(`${API_URL}/collections/${collectionId}/upload-url`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ url }),
  });
  return handleResponse(res);
}

export async function chatWithCollection(collectionId: string, sessionId: string, question: string): Promise<ChatResponse> {
  const res = await fetch(`${API_URL}/collections/${collectionId}/chat`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ sessionId, question }),
  });
  return handleResponse(res);
}

'use client';

import dynamic from 'next/dynamic';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  chatWithCollection,
  chatWithDocument,
  createCollection,
  documentFileUrl,
  getDocumentStatus,
  listCollections,
  listDocuments,
  uploadDocument,
  uploadToCollection,
  uploadUrl,
  uploadUrlToCollection,
  type Citation,
  type CollectionSummary,
  type DocumentSummary,
} from '@/lib/api';

// react-pdf touches browser-only APIs (DOMMatrix, Path2D) that don't exist
// during server-side rendering, so it can only be loaded on the client.
const PdfViewer = dynamic(() => import('@/components/PdfViewer'), { ssr: false });

interface ChatMessage {
  role: 'user' | 'assistant';
  content: string;
  citations?: Citation[];
  followUpQuestions?: string[];
}

type Selection = { type: 'document'; id: string } | { type: 'collection'; id: string };

interface Toast {
  id: number;
  message: string;
}

interface ViewerState {
  documentId: string;
  filename: string;
  page: number;
}

const STATUS_LABEL: Record<DocumentSummary['status'], string> = {
  processing: 'Processing…',
  ready: 'Ready',
  failed: 'Failed',
};

function newSessionId(): string {
  return typeof crypto !== 'undefined' && 'randomUUID' in crypto
    ? crypto.randomUUID()
    : Math.random().toString(36).slice(2);
}

function SkeletonRows({ count }: { count: number }) {
  return (
    <div className="flex flex-col gap-1.5">
      {Array.from({ length: count }, (_, i) => (
        <div key={i} className="h-10 rounded-md bg-black/5 dark:bg-white/10 animate-pulse" />
      ))}
    </div>
  );
}

export default function Home() {
  const [documents, setDocuments] = useState<DocumentSummary[]>([]);
  const [collections, setCollections] = useState<CollectionSummary[]>([]);
  const [selection, setSelection] = useState<Selection | null>(null);
  const [sessionId, setSessionId] = useState<string>(newSessionId());
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [question, setQuestion] = useState('');
  const [uploading, setUploading] = useState(false);
  const [asking, setAsking] = useState(false);
  const [toasts, setToasts] = useState<Toast[]>([]);
  const [viewer, setViewer] = useState<ViewerState | null>(null);
  const [newCollectionName, setNewCollectionName] = useState('');
  const [creatingCollection, setCreatingCollection] = useState(false);
  const [uploadMode, setUploadMode] = useState<'pdf' | 'url'>('pdf');
  const [urlInput, setUrlInput] = useState('');
  const [collectionUploadMode, setCollectionUploadMode] = useState<'pdf' | 'url'>('pdf');
  const [collectionUrlInput, setCollectionUrlInput] = useState('');
  const [documentsLoading, setDocumentsLoading] = useState(true);
  const [collectionsLoading, setCollectionsLoading] = useState(true);
  const [copiedIndex, setCopiedIndex] = useState<number | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const collectionFileInputRef = useRef<HTMLInputElement>(null);
  const questionInputRef = useRef<HTMLInputElement>(null);
  const messagesEndRef = useRef<HTMLDivElement>(null);
  const toastIdRef = useRef(0);

  const pushToast = useCallback((message: string) => {
    const id = ++toastIdRef.current;
    setToasts((prev) => [...prev, { id, message }]);
    setTimeout(() => setToasts((prev) => prev.filter((t) => t.id !== id)), 5000);
  }, []);

  const dismissToast = (id: number) => setToasts((prev) => prev.filter((t) => t.id !== id));

  const refreshDocuments = useCallback(async () => {
    try {
      setDocuments(await listDocuments());
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setDocumentsLoading(false);
    }
  }, [pushToast]);

  const refreshCollections = useCallback(async () => {
    try {
      setCollections(await listCollections());
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setCollectionsLoading(false);
    }
  }, [pushToast]);

  useEffect(() => {
    refreshDocuments();
    refreshCollections();
  }, [refreshDocuments, refreshCollections]);

  // Poll any document still "processing" until it settles into ready/failed -
  // mirrors the status endpoint's intended use as a progress indicator.
  useEffect(() => {
    const hasProcessing = documents.some((d) => d.status === 'processing');
    if (!hasProcessing) return;

    const interval = setInterval(async () => {
      const updates = await Promise.all(
        documents
          .filter((d) => d.status === 'processing')
          .map((d) => getDocumentStatus(d.id).catch(() => null)),
      );
      setDocuments((prev) =>
        prev.map((d) => {
          const update = updates.find((u) => u?.id === d.id);
          return update ? { ...d, status: update.status, pageCount: update.pageCount } : d;
        }),
      );
    }, 2000);

    return () => clearInterval(interval);
  }, [documents]);

  // Keep the transcript pinned to the latest message/typing indicator,
  // like every chat app does, instead of leaving the user to scroll down
  // themselves after every answer.
  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, asking]);

  // "/" jumps into the question box (skipped while already typing
  // somewhere, so it doesn't hijack normal typing), Escape clears any
  // toasts on screen - both standard chat-app conventions.
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isTyping = target?.tagName === 'INPUT' || target?.tagName === 'TEXTAREA';

      if (e.key === '/' && !isTyping) {
        e.preventDefault();
        questionInputRef.current?.focus();
      } else if (e.key === 'Escape') {
        setToasts([]);
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

  const selectedDocument = selection?.type === 'document' ? documents.find((d) => d.id === selection.id) ?? null : null;
  const selectedCollection = selection?.type === 'collection' ? collections.find((c) => c.id === selection.id) ?? null : null;
  const collectionDocuments = selectedCollection ? documents.filter((d) => d.collectionId === selectedCollection.id) : [];

  const resetConversation = () => {
    setSessionId(newSessionId());
    setMessages([]);
    setViewer(null);
  };

  const selectDocument = (doc: DocumentSummary) => {
    setSelection({ type: 'document', id: doc.id });
    resetConversation();
    // URL-sourced documents have no PDF bytes to render - there's nothing
    // for the viewer panel to show.
    if (doc.sourceType === 'pdf') {
      setViewer({ documentId: doc.id, filename: doc.filename, page: 1 });
    }
  };

  const selectCollection = (collection: CollectionSummary) => {
    setSelection({ type: 'collection', id: collection.id });
    resetConversation();
  };

  const handleFileSelected = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setUploading(true);
    try {
      const doc = await uploadDocument(file);
      setDocuments((prev) => [{ ...doc, pageCount: null }, ...prev]);
      setSelection({ type: 'document', id: doc.id });
      resetConversation();
      setViewer({ documentId: doc.id, filename: doc.filename, page: 1 });
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setUploading(false);
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  };

  const handleUrlSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const url = urlInput.trim();
    if (!url || uploading) return;
    setUploading(true);
    try {
      const doc = await uploadUrl(url);
      setDocuments((prev) => [{ ...doc, pageCount: null }, ...prev]);
      setSelection({ type: 'document', id: doc.id });
      resetConversation();
      setUrlInput('');
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setUploading(false);
    }
  };

  const handleCollectionFileSelected = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file || !selectedCollection) return;
    setUploading(true);
    try {
      const doc = await uploadToCollection(selectedCollection.id, file);
      setDocuments((prev) => [{ ...doc, pageCount: null, collectionId: selectedCollection.id }, ...prev]);
      await refreshCollections();
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setUploading(false);
      if (collectionFileInputRef.current) collectionFileInputRef.current.value = '';
    }
  };

  const handleCollectionUrlSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const url = collectionUrlInput.trim();
    if (!url || !selectedCollection || uploading) return;
    setUploading(true);
    try {
      const doc = await uploadUrlToCollection(selectedCollection.id, url);
      setDocuments((prev) => [{ ...doc, pageCount: null, collectionId: selectedCollection.id }, ...prev]);
      await refreshCollections();
      setCollectionUrlInput('');
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setUploading(false);
    }
  };

  const handleCreateCollection = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newCollectionName.trim() || creatingCollection) return;
    setCreatingCollection(true);
    try {
      const collection = await createCollection(newCollectionName.trim());
      setNewCollectionName('');
      await refreshCollections();
      setSelection({ type: 'collection', id: collection.id });
      resetConversation();
    } catch (err) {
      pushToast((err as Error).message);
    } finally {
      setCreatingCollection(false);
    }
  };

  const sendQuestion = async (userQuestion: string) => {
    if (!selection || !userQuestion.trim() || asking) return;

    setMessages((prev) => [...prev, { role: 'user', content: userQuestion }]);
    setAsking(true);

    try {
      const result =
        selection.type === 'document'
          ? await chatWithDocument(selection.id, sessionId, userQuestion)
          : await chatWithCollection(selection.id, sessionId, userQuestion);
      setMessages((prev) => [
        ...prev,
        {
          role: 'assistant',
          content: result.answer,
          citations: result.citations,
          followUpQuestions: result.followUpQuestions,
        },
      ]);
    } catch (err) {
      pushToast((err as Error).message);
      setMessages((prev) => prev.slice(0, -1));
    } finally {
      setAsking(false);
    }
  };

  const handleAsk = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!question.trim()) return;
    const userQuestion = question.trim();
    setQuestion('');
    await sendQuestion(userQuestion);
  };

  const handleSuggestedQuestion = (suggested: string) => {
    sendQuestion(suggested);
  };

  const handleCitationClick = (citation: Citation) => {
    const citedDocument = documents.find((d) => d.id === citation.documentId);
    if (citedDocument?.sourceType === 'url') {
      if (citedDocument.sourceUrl) window.open(citedDocument.sourceUrl, '_blank', 'noopener,noreferrer');
      return;
    }
    setViewer({ documentId: citation.documentId, filename: citation.filename, page: citation.pageNumber });
  };

  const handleCopy = async (index: number, text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedIndex(index);
      setTimeout(() => setCopiedIndex((cur) => (cur === index ? null : cur)), 1500);
    } catch {
      pushToast('Could not copy to clipboard');
    }
  };

  const chatTitle = selectedDocument?.filename ?? selectedCollection?.name ?? null;

  return (
    <div className="flex flex-1 min-h-0">
      <aside className="w-72 shrink-0 border-r border-black/10 dark:border-white/15 flex flex-col p-4 gap-5 overflow-y-auto">
        <div>
          <h1 className="text-lg font-semibold mb-2">Chat with PDFs</h1>

          <div className="flex rounded-md overflow-hidden border border-black/15 dark:border-white/20 text-xs mb-2">
            <button
              type="button"
              onClick={() => setUploadMode('pdf')}
              className={`flex-1 py-1.5 font-medium transition-colors ${
                uploadMode === 'pdf' ? 'bg-blue-600 text-white' : 'hover:bg-black/5 dark:hover:bg-white/10'
              }`}
            >
              Upload PDF
            </button>
            <button
              type="button"
              onClick={() => setUploadMode('url')}
              className={`flex-1 py-1.5 font-medium transition-colors ${
                uploadMode === 'url' ? 'bg-blue-600 text-white' : 'hover:bg-black/5 dark:hover:bg-white/10'
              }`}
            >
              Add URL
            </button>
          </div>

          {uploadMode === 'pdf' ? (
            <>
              <button
                onClick={() => fileInputRef.current?.click()}
                disabled={uploading}
                className="w-full rounded-md bg-blue-600 text-white py-2 text-sm font-medium disabled:opacity-50 hover:bg-blue-700 transition-colors"
              >
                {uploading ? 'Uploading…' : 'Choose PDF file'}
              </button>
              <input
                ref={fileInputRef}
                type="file"
                accept="application/pdf"
                className="hidden"
                onChange={handleFileSelected}
                suppressHydrationWarning
              />
            </>
          ) : (
            <form onSubmit={handleUrlSubmit} className="flex flex-col gap-1.5">
              <input
                value={urlInput}
                onChange={(e) => setUrlInput(e.target.value)}
                placeholder="https://your-portfolio.com"
                className="rounded-md border border-black/15 dark:border-white/20 bg-transparent px-2 py-1.5 text-sm"
              />
              <button
                type="submit"
                disabled={uploading || !urlInput.trim()}
                className="w-full rounded-md bg-blue-600 text-white py-2 text-sm font-medium disabled:opacity-50 hover:bg-blue-700 transition-colors"
              >
                {uploading ? 'Adding…' : 'Add URL'}
              </button>
            </form>
          )}
        </div>

        <div className="flex flex-col gap-1">
          <h2 className="text-xs font-semibold uppercase tracking-wide text-black/50 dark:text-white/50 mb-1">
            Documents
          </h2>
          {documentsLoading ? (
            <SkeletonRows count={2} />
          ) : documents.length === 0 ? (
            <p className="text-sm text-black/50 dark:text-white/50">No documents yet.</p>
          ) : null}
          {!documentsLoading && documents.map((doc) => (
            <button
              key={doc.id}
              onClick={() => selectDocument(doc)}
              disabled={doc.status !== 'ready'}
              className={`text-left rounded-md px-3 py-2 text-sm transition-colors ${
                selection?.type === 'document' && selection.id === doc.id
                  ? 'bg-blue-600 text-white'
                  : 'hover:bg-black/5 dark:hover:bg-white/10'
              } disabled:opacity-50 disabled:cursor-not-allowed`}
            >
              <div className="truncate font-medium">
                {doc.sourceType === 'url' ? '🌐 ' : '📄 '}
                {doc.filename}
              </div>
              <div className="text-xs opacity-75">
                {STATUS_LABEL[doc.status]}
                {doc.pageCount && doc.sourceType === 'pdf' ? ` · ${doc.pageCount} pages` : ''}
                {doc.collectionId ? ' · in collection' : ''}
              </div>
            </button>
          ))}
        </div>

        <div className="flex flex-col gap-1">
          <h2 className="text-xs font-semibold uppercase tracking-wide text-black/50 dark:text-white/50 mb-1">
            Collections
          </h2>
          {collectionsLoading && <SkeletonRows count={1} />}
          {!collectionsLoading && collections.map((c) => (
            <button
              key={c.id}
              onClick={() => selectCollection(c)}
              className={`text-left rounded-md px-3 py-2 text-sm transition-colors ${
                selection?.type === 'collection' && selection.id === c.id
                  ? 'bg-blue-600 text-white'
                  : 'hover:bg-black/5 dark:hover:bg-white/10'
              }`}
            >
              <div className="truncate font-medium">{c.name}</div>
              <div className="text-xs opacity-75">{c.documentCount} document(s)</div>
            </button>
          ))}
          <form onSubmit={handleCreateCollection} className="flex gap-1 mt-1">
            <input
              value={newCollectionName}
              onChange={(e) => setNewCollectionName(e.target.value)}
              placeholder="New collection name"
              className="flex-1 min-w-0 rounded-md border border-black/15 dark:border-white/20 bg-transparent px-2 py-1 text-xs"
            />
            <button
              type="submit"
              disabled={creatingCollection || !newCollectionName.trim()}
              className="rounded-md bg-black/10 dark:bg-white/15 px-2 py-1 text-xs font-medium disabled:opacity-50 shrink-0"
            >
              Add
            </button>
          </form>
        </div>
      </aside>

      <main className="flex-1 flex flex-col min-h-0">
        <div className="pointer-events-none fixed top-4 right-4 z-50 flex flex-col gap-2 items-end">
          {toasts.map((t) => (
            <div
              key={t.id}
              role="alert"
              className="pointer-events-auto animate-toast-in max-w-sm rounded-md border border-red-500/30 bg-red-500/10 text-red-600 dark:text-red-400 text-sm px-3 py-2 shadow-lg backdrop-blur-sm flex items-start gap-2"
            >
              <span className="flex-1">{t.message}</span>
              <button
                type="button"
                onClick={() => dismissToast(t.id)}
                className="text-red-600/70 dark:text-red-400/70 hover:text-red-600 dark:hover:text-red-400 shrink-0"
                aria-label="Dismiss"
              >
                ×
              </button>
            </div>
          ))}
        </div>
        <div className="flex-1 flex min-h-0">
        {!selection ? (
          <div className="flex-1 flex items-center justify-center text-black/50 dark:text-white/50 text-sm">
            Upload a PDF or add a URL (e.g. a portfolio link), or select a document or collection from the sidebar to start chatting.
          </div>
        ) : (
          <>
            <section className="flex-1 flex flex-col min-h-0 min-w-0">
              {selectedCollection && (
                <div className="border-b border-black/10 dark:border-white/15 px-4 py-2 flex items-center justify-between gap-2 text-sm">
                  <span className="text-black/60 dark:text-white/60 truncate">
                    {collectionDocuments.map((d) => d.filename).join(', ') || 'No documents yet'}
                  </span>
                  <div className="flex items-center gap-1 shrink-0">
                    {collectionUploadMode === 'url' ? (
                      <form onSubmit={handleCollectionUrlSubmit} className="flex gap-1">
                        <input
                          value={collectionUrlInput}
                          onChange={(e) => setCollectionUrlInput(e.target.value)}
                          placeholder="https://…"
                          autoFocus
                          className="w-40 rounded-md border border-black/15 dark:border-white/20 bg-transparent px-2 py-1 text-xs"
                        />
                        <button
                          type="submit"
                          disabled={uploading || !collectionUrlInput.trim()}
                          className="rounded-md bg-black/10 dark:bg-white/15 px-2 py-1 text-xs font-medium disabled:opacity-50 shrink-0"
                        >
                          {uploading ? '…' : 'Add'}
                        </button>
                        <button
                          type="button"
                          onClick={() => setCollectionUploadMode('pdf')}
                          className="rounded-md px-1.5 py-1 text-xs text-black/50 dark:text-white/50 shrink-0"
                        >
                          ×
                        </button>
                      </form>
                    ) : (
                      <>
                        <button
                          onClick={() => collectionFileInputRef.current?.click()}
                          disabled={uploading}
                          className="rounded-md bg-black/10 dark:bg-white/15 px-2 py-1 text-xs font-medium disabled:opacity-50 shrink-0"
                        >
                          {uploading ? 'Uploading…' : '+ Add PDF'}
                        </button>
                        <button
                          onClick={() => setCollectionUploadMode('url')}
                          className="rounded-md bg-black/10 dark:bg-white/15 px-2 py-1 text-xs font-medium shrink-0"
                        >
                          + Add URL
                        </button>
                      </>
                    )}
                  </div>
                  <input
                    ref={collectionFileInputRef}
                    type="file"
                    accept="application/pdf"
                    className="hidden"
                    onChange={handleCollectionFileSelected}
                    suppressHydrationWarning
                  />
                </div>
              )}

              <div className="flex-1 overflow-y-auto p-4 flex flex-col gap-3">
                {messages.length === 0 && (
                  <p className="text-sm text-black/50 dark:text-white/50">Ask a question about {chatTitle}.</p>
                )}
                {messages.map((msg, i) => (
                  <div
                    key={i}
                    className={`flex flex-col animate-message-in ${msg.role === 'user' ? 'items-end' : 'items-start'} gap-2`}
                  >
                    <div
                      className={`max-w-[75%] rounded-lg px-3 py-2 text-sm whitespace-pre-wrap ${
                        msg.role === 'user' ? 'bg-blue-600 text-white' : 'bg-black/5 dark:bg-white/10'
                      }`}
                    >
                      {msg.content}
                      {msg.citations && msg.citations.length > 0 && (
                        <div className="mt-2 flex flex-wrap gap-1">
                          {msg.citations.map((c, ci) => {
                            const isUrlSource = documents.find((d) => d.id === c.documentId)?.sourceType === 'url';
                            return (
                              <button
                                key={ci}
                                type="button"
                                title={c.snippet}
                                onClick={() => handleCitationClick(c)}
                                className="text-xs rounded bg-black/10 dark:bg-white/15 px-1.5 py-0.5 hover:bg-black/20 dark:hover:bg-white/25 transition-colors cursor-pointer"
                              >
                                {isUrlSource ? `🌐 ${c.filename}` : `${c.filename} p.${c.pageNumber}`}
                              </button>
                            );
                          })}
                        </div>
                      )}
                    </div>

                    {msg.role === 'assistant' && (
                      <button
                        type="button"
                        onClick={() => handleCopy(i, msg.content)}
                        className="text-xs text-black/40 dark:text-white/40 hover:text-black/70 dark:hover:text-white/70 transition-colors -mt-1"
                      >
                        {copiedIndex === i ? 'Copied!' : 'Copy'}
                      </button>
                    )}

                    {/* Only the latest answer's suggestions stay actionable - older
                        ones would just clutter the transcript once the conversation
                        has moved on. */}
                    {msg.role === 'assistant' &&
                      i === messages.length - 1 &&
                      !asking &&
                      msg.followUpQuestions &&
                      msg.followUpQuestions.length > 0 && (
                        <div className="flex flex-wrap gap-1.5 max-w-[85%]">
                          {msg.followUpQuestions.map((q, qi) => (
                            <button
                              key={qi}
                              type="button"
                              onClick={() => handleSuggestedQuestion(q)}
                              className="text-xs rounded-full border border-blue-600/30 text-blue-600 dark:text-blue-400 dark:border-blue-400/30 px-3 py-1 hover:bg-blue-600/10 transition-colors cursor-pointer"
                            >
                              {q}
                            </button>
                          ))}
                        </div>
                      )}
                  </div>
                ))}
                {asking && (
                  <div className="self-start flex items-center gap-1 text-sm text-black/50 dark:text-white/50">
                    <span className="inline-block h-1.5 w-1.5 rounded-full bg-current animate-bounce [animation-delay:-0.3s]" />
                    <span className="inline-block h-1.5 w-1.5 rounded-full bg-current animate-bounce [animation-delay:-0.15s]" />
                    <span className="inline-block h-1.5 w-1.5 rounded-full bg-current animate-bounce" />
                  </div>
                )}
                <div ref={messagesEndRef} />
              </div>

              <form onSubmit={handleAsk} className="border-t border-black/10 dark:border-white/15 p-4 flex gap-2">
                <input
                  ref={questionInputRef}
                  value={question}
                  onChange={(e) => setQuestion(e.target.value)}
                  placeholder="Ask a question… (press / to focus)"
                  className="flex-1 rounded-md border border-black/15 dark:border-white/20 bg-transparent px-3 py-2 text-sm"
                />
                <button
                  type="submit"
                  disabled={asking || !question.trim()}
                  className="rounded-md bg-blue-600 text-white px-4 py-2 text-sm font-medium disabled:opacity-50 hover:bg-blue-700 transition-colors"
                >
                  Send
                </button>
              </form>
            </section>

            {viewer && (
              <section className="w-[45%] shrink-0 border-l border-black/10 dark:border-white/15 min-h-0">
                <PdfViewer
                  fileUrl={documentFileUrl(viewer.documentId)}
                  filename={viewer.filename}
                  pageNumber={viewer.page}
                  onPageChange={(page) => setViewer((v) => (v ? { ...v, page } : v))}
                />
              </section>
            )}
          </>
        )}
        </div>
      </main>
    </div>
  );
}

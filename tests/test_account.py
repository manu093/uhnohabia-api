"""Borrado de cuenta: se borra lo propio y las listas compartidas quedan para los demas."""
from api import account


class Ref:
    def __init__(self, store, path):
        self.store, self.path = store, path

    def collection(self, name):
        return Col(self.store, f"{self.path}/{name}")

    def delete(self):
        self.store.pop(self.path, None)

    def update(self, data):
        self.store[self.path].update(data)


class Doc:
    def __init__(self, store, path):
        self.reference = Ref(store, path)
        self._data = store[path]

    def to_dict(self):
        return dict(self._data)


class Col:
    def __init__(self, store, path, filters=()):
        self.store, self.path, self.filters = store, path, filters

    def document(self, doc_id):
        return Ref(self.store, f"{self.path}/{doc_id}")

    def where(self, field=None, op=None, value=None, filter=None):
        if filter is not None:
            field, op, value = filter.field_path, filter.op_string, filter.value
        return Col(self.store, self.path, self.filters + ((field, op, value),))

    def stream(self):
        prefix = self.path + "/"
        for path, data in list(self.store.items()):
            rest = path[len(prefix):] if path.startswith(prefix) else None
            if rest is None or "/" in rest:
                continue
            ok = all((value in data.get(f, [])) if op == "array_contains" else data.get(f) == value
                     for f, op, value in self.filters)
            if ok:
                yield Doc(self.store, path)


class Batch:
    def __init__(self):
        self.refs = []

    def delete(self, ref):
        self.refs.append(ref)

    def commit(self):
        for r in self.refs:
            r.delete()
        self.refs = []


class FakeDb:
    def __init__(self, store):
        self.store = store

    def collection(self, name):
        return Col(self.store, name)

    def batch(self):
        return Batch()


def test_delete_user_data_keeps_shared_lists_for_others():
    store = {
        "shoppingLists/mia": {"members": ["u1"], "ownerId": "u1"},
        "shoppingLists/mia/products/p1": {"name": "Yerba"},
        "shoppingLists/compartida": {"members": ["u1", "u2"], "ownerId": "u1", "isShared": True},
        "shoppingLists/compartida/products/p2": {"name": "Pan"},
        "shoppingLists/ajena": {"members": ["u3"], "ownerId": "u3"},
        "knownProducts/u1_yerba": {"ownerId": "u1"},
        "knownProducts/u3_pan": {"ownerId": "u3"},
        "supermarkets/s1": {"userId": "u1"},
        "notifications/n1": {"userId": "u1"},
        "users/u1": {},
        "users/u1/categories/c1": {"name": "Almacén"},
        "userSettings/u1": {"selectedMediosPago": [1]},
    }
    stats = account.delete_user_data(FakeDb(store), "u1")

    assert stats["listas_borradas"] == 1 and stats["listas_dejadas"] == 1
    assert sorted(store) == ["knownProducts/u3_pan", "shoppingLists/ajena", "shoppingLists/compartida",
                             "shoppingLists/compartida/products/p2"]
    assert store["shoppingLists/compartida"] == {"members": ["u2"], "ownerId": "u2", "isShared": False}


def test_delete_account_requires_session():
    from fastapi.testclient import TestClient
    from main import app
    r = TestClient(app).delete("/account")
    assert r.status_code in (401, 503)

"""Borrado de cuenta (requisito de Google Play): todos los datos del usuario en Firestore,
sus tokens de Alexa y, al final, el usuario de Firebase Auth."""
import logging

try:
    from google.cloud.firestore_v1.base_query import FieldFilter
except ImportError:  # tests sin la libreria
    FieldFilter = None

log = logging.getLogger(__name__)

# Colecciones con un documento por item y el campo que dice de quien es
OWNED_COLLECTIONS = (
    ("knownProducts", "ownerId"),
    ("supermarkets", "userId"),
    ("manualPrices", "userId"),
    ("affinityPrograms", "userId"),
    ("notifications", "userId"),
)


def _where(col, field, op, value):
    if FieldFilter is not None:
        return col.where(filter=FieldFilter(field, op, value))
    return col.where(field, op, value)


def _delete_query(db, query) -> int:
    n = 0
    batch = db.batch()
    for doc in query.stream():
        batch.delete(doc.reference)
        n += 1
        if n % 400 == 0:
            batch.commit()
            batch = db.batch()
    batch.commit()
    return n


def delete_user_data(db, uid: str) -> dict:
    """Borra lo del usuario. Las listas compartidas no se borran: solo se lo saca de 'members'
    (y deja de estar compartida si queda una sola persona)."""
    stats = {"listas_borradas": 0, "listas_dejadas": 0}
    lists = _where(db.collection("shoppingLists"), "members", "array_contains", uid)
    for doc in lists.stream():
        members = [m for m in (doc.to_dict() or {}).get("members", []) if m != uid]
        if members:
            update = {"members": members}
            if len(members) <= 1:
                update["isShared"] = False
            if (doc.to_dict() or {}).get("ownerId") == uid:
                update["ownerId"] = members[0]
            doc.reference.update(update)
            stats["listas_dejadas"] += 1
        else:
            _delete_query(db, doc.reference.collection("products"))
            doc.reference.delete()
            stats["listas_borradas"] += 1

    for name, field in OWNED_COLLECTIONS:
        stats[name] = _delete_query(db, _where(db.collection(name), field, "==", uid))

    user_ref = db.collection("users").document(uid)
    stats["categorias"] = _delete_query(db, user_ref.collection("categories"))
    user_ref.delete()
    db.collection("userSettings").document(uid).delete()
    return stats

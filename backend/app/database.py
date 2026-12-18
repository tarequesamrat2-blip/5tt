from typing import Generator

from sqlalchemy import create_engine
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker

from app.config import get_settings


class Base(DeclarativeBase):
    pass


def create_engine_instance(database_url: str | None = None):
    url = database_url or get_settings().database_url
    connect_args = {"check_same_thread": False} if url.startswith("sqlite") else {}
    return create_engine(url, pool_pre_ping=True, future=True, connect_args=connect_args)


engine = create_engine_instance()


def create_session_factory(database_url: str | None = None) -> sessionmaker[Session]:
    target_engine = engine if database_url is None else create_engine_instance(database_url)
    return sessionmaker(bind=target_engine, autoflush=False, autocommit=False, expire_on_commit=False)


SessionLocal = create_session_factory()


def init_db() -> None:
    import app.models  # noqa: F401
    Base.metadata.create_all(bind=engine)


def get_db() -> Generator[Session, None, None]:
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()
